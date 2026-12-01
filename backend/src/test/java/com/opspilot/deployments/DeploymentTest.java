package com.opspilot.deployments;

import com.opspilot.operations.OperationalEvents;

import static org.junit.jupiter.api.Assertions.*;
import com.opspilot.identity.RegistrationRequest;
import com.opspilot.identity.RegistrationService;
import com.opspilot.identity.WorkspaceAccess;
import com.opspilot.registry.ServiceRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest
@Transactional
class DeploymentTest {
    private final JdbcTemplate jdbc;
    private final RegistrationService registration;
    private final ServiceRegistry registry;
    private final WorkspaceAccess access;

    @Autowired
    DeploymentTest(JdbcTemplate jdbc, RegistrationService registration, ServiceRegistry registry, WorkspaceAccess access) {
        this.jdbc = jdbc; this.registration = registration; this.registry = registry; this.access = access;
    }

    private static String key() { return (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", ""); }

    private static String signature(String secret, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    private static byte[] body(String json) { return json.getBytes(StandardCharsets.UTF_8); }

    @Test
    void encryptsCredentialsAndAuthenticatesOnlyMatchingWebhookBodies() throws Exception {
        var secrets = new GitHubSecrets(key());
        UUID id = UUID.randomUUID();
        String secret = secrets.newSecret();
        byte[] ciphertext = secrets.encrypt(id, secret);
        assertFalse(new String(ciphertext, StandardCharsets.UTF_8).contains(secret));
        byte[] payload = body("{}");
        String signed = signature(secret, payload);
        assertTrue(secrets.verify(id, ciphertext, signed, payload));
        assertFalse(secrets.verify(id, ciphertext, signed, body("{\"x\":1}")));
        assertFalse(secrets.verify(UUID.randomUUID(), ciphertext, signed, payload));
        assertFalse(secrets.verify(id, ciphertext, "sha256=invalid", payload));
        assertFalse(new GitHubSecrets(key()).verify(id, ciphertext, signed, payload));
        assertFalse(new GitHubSecrets("").enabled());
    }

    @Test
    void tracksDistinctWorkflowAndDeploymentEventsWithIsolationAndDeduplication() throws Exception {
        String username = "test-" + UUID.randomUUID();
        var account = registration.register(new RegistrationRequest(username, username + "@example.test", "ExamplePassword123!"));
        UUID workspace = account.workspaceId();
        var service = registry.create(workspace, () -> username, new ServiceRegistry.ServiceInput("Example", "https://example.com", ServiceRegistry.Environment.PRODUCTION, ServiceRegistry.ServiceType.API, true));
        var secrets = new GitHubSecrets(key());
        var api = new DeploymentApi(jdbc, access, secrets, new OperationalEvents(jdbc));
        var webhook = new GitHubWebhookService(jdbc, secrets, new OperationalEvents(jdbc));
        var input = new DeploymentApi.IntegrationInput("Example/Project", service.id());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                () -> new DeploymentApi(jdbc, access, new GitHubSecrets(""), new OperationalEvents(jdbc)).integrate(workspace, () -> username, input)).getStatusCode());
        var credential = api.integrate(workspace, () -> username, input).getBody();
        assertNotNull(credential);
        assertEquals("example/project", api.summary(workspace, () -> username).integrations().getFirst().repository());
        UUID id = credential.integrationId();
        byte[] ping = body("{\"repository\":{\"full_name\":\"Example/Project\"}}");
        webhook.receive(id, "ping", UUID.randomUUID(), signature(credential.secret(), ping), ping);
        assertNotNull(api.summary(workspace, () -> username).integrations().getFirst().lastReceivedAt());
        Instant now = Instant.now();
        byte[] workflow = body("""
                {"repository":{"full_name":"example/project"},"workflow_run":{"id":12,"run_attempt":1,
                "name":"CI","head_branch":"main","head_sha":"abcdef0123456789","status":"completed","conclusion":"success","updated_at":"%s"}}
                """.formatted(now));
        UUID delivery = UUID.randomUUID();
        String signed = signature(credential.secret(), workflow);
        webhook.receive(id, "workflow_run", delivery, signed, workflow);
        webhook.receive(id, "workflow_run", delivery, signed, workflow);
        webhook.receive(id, "workflow_run", UUID.randomUUID(), signed, workflow);
        var first = api.summary(workspace, () -> username).records();
        assertEquals(1, first.size());
        assertEquals("WORKFLOW", first.getFirst().kind());
        assertEquals("SUCCESS", first.getFirst().conclusion());
        byte[] deployment = body("""
                {"repository":{"full_name":"example/project"},"deployment":{"id":42,"ref":"main","sha":"abcdef0123456789","environment":"production","created_at":"%s"},"deployment_status":{"state":"success","created_at":"%s"}}
                """.formatted(now.minusSeconds(10), now));
        webhook.receive(id, "deployment_status", UUID.randomUUID(), signature(credential.secret(), deployment), deployment);
        byte[] requested = body("""
                {"repository":{"full_name":"example/project"},"deployment":{"id":42,"ref":"main","sha":"abcdef0123456789","environment":"production","created_at":"%s"}}
                """.formatted(now.minusSeconds(10)));
        webhook.receive(id, "deployment", UUID.randomUUID(), signature(credential.secret(), requested), requested);
        var history = api.summary(workspace, () -> username).records();
        assertEquals(2, history.size());
        assertEquals("SUCCESS", history.stream().filter(event -> event.kind().equals("DEPLOYMENT")).findFirst().orElseThrow().status());
        api.record(workspace, () -> username, new DeploymentApi.ManualInput(service.id(), "Verified in hosting dashboard", "main", "abcdef0", DeploymentApi.ManualStatus.SUCCESS));
        assertTrue(api.summary(workspace, () -> username).records().stream().anyMatch(event -> event.source().equals("MANUAL")));
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> webhook.receive(id, "workflow_run", UUID.randomUUID(), "sha256=invalid", workflow)).getStatusCode());
        byte[] wrong = body("{\"repository\":{\"full_name\":\"other/project\"}}");
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> webhook.receive(id, "ping", UUID.randomUUID(), signature(credential.secret(), wrong), wrong)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> api.summary(UUID.randomUUID(), () -> username)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> api.record(workspace, () -> username, new DeploymentApi.ManualInput(UUID.randomUUID(), "Other", "", "", DeploymentApi.ManualStatus.SUCCESS))).getStatusCode());
        api.revoke(workspace, () -> username, new DeploymentApi.Revoke(id));
        assertFalse(api.summary(workspace, () -> username).integrations().getFirst().active());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> webhook.receive(id, "ping", UUID.randomUUID(), signature(credential.secret(), ping), ping)).getStatusCode());
        var rotated = api.integrate(workspace, () -> username, input).getBody();
        assertNotNull(rotated);
        assertEquals(id, rotated.integrationId());
        assertNotEquals(credential.secret(), rotated.secret());
        jdbc.update("UPDATE workspace_members SET role = 'VIEWER' WHERE workspace_id = ?", workspace);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> api.revoke(workspace, () -> username, new DeploymentApi.Revoke(id))).getStatusCode());
    }
}
