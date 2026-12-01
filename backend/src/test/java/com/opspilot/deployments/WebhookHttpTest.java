package com.opspilot.deployments;

import static org.junit.jupiter.api.Assertions.*;
import com.opspilot.identity.RegistrationRequest;
import com.opspilot.identity.RegistrationService;
import com.opspilot.registry.ServiceRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WebhookHttpTest {
    private static final String KEY = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
    @LocalServerPort int port;
    private final RegistrationService registration;
    private final ServiceRegistry registry;
    private final DeploymentApi deployments;
    private final JdbcTemplate jdbc;

    @Autowired
    WebhookHttpTest(RegistrationService registration, ServiceRegistry registry, DeploymentApi deployments, JdbcTemplate jdbc) {
        this.registration = registration; this.registry = registry; this.deployments = deployments; this.jdbc = jdbc;
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("opspilot.github.webhook-key", () -> KEY);
    }

    @Test
    void signedWebhookNeedsNoBrowserSessionButOtherWritesStillRequireCsrf() throws Exception {
        String username = "test-" + UUID.randomUUID();
        var account = registration.register(new RegistrationRequest(username, username + "@example.test", "ExamplePassword123!"));
        try (HttpClient client = HttpClient.newHttpClient()) {
            var service = registry.create(account.workspaceId(), () -> username,
                    new ServiceRegistry.ServiceInput("Example", "https://example.com", ServiceRegistry.Environment.PRODUCTION, ServiceRegistry.ServiceType.API, true));
            var credential = deployments.integrate(account.workspaceId(), () -> username,
                    new DeploymentApi.IntegrationInput("owner/repo", service.id())).getBody();
            assertNotNull(credential);
            String payload = "{\"repository\":{\"full_name\":\"owner/repo\"}}";
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(credential.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = "sha256=" + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
            String path = "/api/v1/webhooks/github/" + credential.integrationId();
            assertEquals(204, client.send(webhook(path, payload, signature), HttpResponse.BodyHandlers.discarding()).statusCode());
            assertEquals(401, client.send(webhook(path, payload, "sha256=invalid"), HttpResponse.BodyHandlers.discarding()).statusCode());
            String alteredPayload = "{\"repository\":{\"full_name\":\"other/repo\"}}";
            assertEquals(401, client.send(webhook(path, alteredPayload, signature), HttpResponse.BodyHandlers.discarding()).statusCode());
            var unsigned = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json").header("X-GitHub-Event", "ping")
                    .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                    .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
            assertEquals(400, client.send(unsigned, HttpResponse.BodyHandlers.discarding()).statusCode());
            var protectedMethod = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .PUT(HttpRequest.BodyPublishers.ofString(payload)).build();
            assertEquals(403, client.send(protectedMethod, HttpResponse.BodyHandlers.discarding()).statusCode());
            var protectedWrite = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/deployments/manual"))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
            assertEquals(403, client.send(protectedWrite, HttpResponse.BodyHandlers.discarding()).statusCode());
        } finally {
            jdbc.update("DELETE FROM workspaces WHERE id = ?", account.workspaceId());
            jdbc.update("DELETE FROM users WHERE id = ?", account.userId());
        }
    }

    private HttpRequest webhook(String path, String body, String signature) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json").header("X-GitHub-Event", "ping")
                .header("X-GitHub-Delivery", UUID.randomUUID().toString()).header("X-Hub-Signature-256", signature)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }
}
