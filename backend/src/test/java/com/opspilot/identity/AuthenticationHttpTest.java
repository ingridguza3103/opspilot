package com.opspilot.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthenticationHttpTest {
    private static final String PASSWORD = "ExamplePassword123!";
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String JSON = "application/json";
    private static final String ME = "/api/v1/auth/me";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String LOGOUT = "/api/v1/auth/logout";
    private static final String REGISTER = "/api/v1/auth/register";
    private static final String WORKSPACES = "/api/v1/workspaces";

    @LocalServerPort int port;
    private final RegistrationService registration;
    private final JdbcTemplate jdbc;
    private final JdbcIndexedSessionRepository sessions;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    AuthenticationHttpTest(RegistrationService registration, JdbcTemplate jdbc,
            JdbcIndexedSessionRepository sessions) {
        this.registration = registration;
        this.jdbc = jdbc;
        this.sessions = sessions;
    }

    @Test
    void authenticatesAndPersistsIsolatedSessions() throws Exception {
        String name = "test-" + UUID.randomUUID();
        String otherName = "test-" + UUID.randomUUID();
        var first = registration.register(new RegistrationRequest(name, name + "@example.test", PASSWORD));
        var second = registration.register(new RegistrationRequest(otherName, otherName + "@example.test", PASSWORD));
        try {
            assertNotNull(sessions);
            CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
            try (HttpClient client = HttpClient.newBuilder().cookieHandler(cookies)
                    .connectTimeout(Duration.ofSeconds(10)).build()) {
                assertEquals(401, get(client, ME).statusCode());
                assertEquals(401, get(client, WORKSPACES).statusCode());
                String token = csrf(client);
                String before = sessionCookie(cookies);
                assertEquals(403, post(client, LOGIN, FORM, loginBody(name, PASSWORD), null).statusCode());
                assertEquals(401, post(client, LOGIN, FORM, loginBody(name, "incorrect-password"), token).statusCode());
                assertEquals(401, post(client, LOGIN, FORM, loginBody("missing-" + name, PASSWORD), token).statusCode());
                assertEquals(204, post(client, LOGIN, FORM, loginBody(name.toUpperCase(java.util.Locale.ROOT), PASSWORD), token).statusCode());
                assertNotEquals(before, sessionCookie(cookies));
                assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?", Integer.class, name));
                var me = get(client, ME);
                assertEquals(200, me.statusCode());
                assertEquals(first.userId().toString(), objectMapper.readTree(me.body()).get("userId").asText());
                assertFalse(me.body().contains("password"));
                var listed = get(client, WORKSPACES);
                assertEquals(200, listed.statusCode());
                var entries = objectMapper.readTree(listed.body());
                assertEquals(1, entries.size());
                assertEquals(first.workspaceId().toString(), entries.get(0).get("workspaceId").asText());
                assertEquals("OWNER", entries.get(0).get("role").asText());
                assertEquals(403, post(client, LOGOUT, FORM, "", null).statusCode());
                assertEquals(204, post(client, LOGOUT, FORM, "", csrf(client)).statusCode());
                assertEquals(401, get(client, ME).statusCode());
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?", Integer.class, name));
                assertEquals(204, post(client, LOGIN, FORM, loginBody(otherName + "@example.test", PASSWORD), csrf(client)).statusCode());
                var otherWorkspaces = objectMapper.readTree(get(client, WORKSPACES).body());
                assertEquals(1, otherWorkspaces.size());
                assertEquals(second.workspaceId().toString(), otherWorkspaces.get(0).get("workspaceId").asText());
                assertEquals(204, post(client, LOGOUT, FORM, "", csrf(client)).statusCode());
            }
        } finally {
            for (var account : java.util.List.of(first, second)) {
                jdbc.update("DELETE FROM spring_session WHERE principal_name = ?", account.username());
                jdbc.update("DELETE FROM workspaces WHERE id = ?", account.workspaceId());
                jdbc.update("DELETE FROM users WHERE id = ?", account.userId());
            }
        }
    }

    @Test
    void preservesRegistrationErrorResponses() throws Exception {
        try (HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build()) {
            assertEquals(403, post(client, REGISTER, JSON, "{}", null).statusCode());
            assertEquals(400, post(client, REGISTER, JSON, "{}", csrf(client)).statusCode());
            assertEquals(200, get(client, "/api/v1/status").statusCode());
            assertEquals(200, get(client, "/actuator/health").statusCode());
        }
    }

    @Test
    void changesCredentialsAndRevokesOtherSessions() throws Exception {
        String name = "account-" + UUID.randomUUID();
        String otherName = "account-" + UUID.randomUUID();
        String newEmail = name + "@new.example.test";
        String newPassword = "ChangedPassword456!";
        var first = registration.register(new RegistrationRequest(name, name + "@example.test", PASSWORD));
        var second = registration.register(new RegistrationRequest(otherName, otherName + "@example.test", PASSWORD));
        try (HttpClient client = accountClient(); HttpClient otherSession = accountClient()) {
            assertEquals(401, post(client, "/api/v1/account/email", JSON,
                    objectMapper.writeValueAsString(new AccountManagementApi.EmailChange(PASSWORD, newEmail)), csrf(client)).statusCode());
            login(client, name, PASSWORD);
            login(otherSession, name, PASSWORD);
            String emailPath = "/api/v1/account/email";
            assertEquals(403, post(client, emailPath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.EmailChange(PASSWORD, newEmail)), null).statusCode());
            assertEquals(403, post(client, emailPath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.EmailChange("wrong-password", newEmail)), csrf(client)).statusCode());
            assertEquals(409, post(client, emailPath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.EmailChange(PASSWORD, otherName + "@example.test")), csrf(client)).statusCode());
            assertEquals(204, post(client, emailPath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.EmailChange(PASSWORD, newEmail)), csrf(client)).statusCode());
            assertEquals(401, get(client, ME).statusCode());
            assertEquals(401, get(otherSession, ME).statusCode());
            login(client, newEmail, PASSWORD);
            login(otherSession, newEmail, PASSWORD);
            assertEquals(newEmail, objectMapper.readTree(get(client, ME).body()).get("email").asText());
            String passwordPath = "/api/v1/account/password";
            assertEquals(400, post(client, passwordPath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.PasswordChange(PASSWORD, PASSWORD)), csrf(client)).statusCode());
            assertEquals(400, post(client, passwordPath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.PasswordChange(PASSWORD, "é".repeat(40))), csrf(client)).statusCode());
            assertEquals(204, post(client, passwordPath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.PasswordChange(PASSWORD, newPassword)), csrf(client)).statusCode());
            assertEquals(401, get(client, ME).statusCode());
            assertEquals(401, get(otherSession, ME).statusCode());
            assertEquals(401, post(client, LOGIN, FORM, loginBody(name, PASSWORD), csrf(client)).statusCode());
            login(client, name, newPassword);
            assertEquals(200, get(client, ME).statusCode());
            // A session that somehow survives ledger deletion must still fail its revision check.
            jdbc.update("UPDATE users SET credential_revision = credential_revision + 1 WHERE id = ?", first.userId());
            assertEquals(401, get(client, ME).statusCode());
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?", Integer.class, name));
        } finally {
            cleanAccount(first);
            cleanAccount(second);
        }
    }

    @Test
    void restrictsWorkspaceRenamingAndProtectsSharedWorkspaceDeletion() throws Exception {
        String name = "account-" + UUID.randomUUID();
        String otherName = "account-" + UUID.randomUUID();
        var first = registration.register(new RegistrationRequest(name, name + "@example.test", PASSWORD));
        var second = registration.register(new RegistrationRequest(otherName, otherName + "@example.test", PASSWORD));
        UUID membership = UUID.randomUUID();
        try (HttpClient client = accountClient(); HttpClient otherClient = accountClient()) {
            assertEquals(401, get(client, "/api/v1/monitoring/targets").statusCode());
            login(client, name, PASSWORD);
            login(otherClient, otherName, PASSWORD);
            var targets = objectMapper.readTree(get(client, "/api/v1/monitoring/targets").body());
            assertEquals(com.opspilot.monitoring.MonitoringTarget.values().length, targets.size());
            assertEquals(204, rename(client, first.workspaceId(), "My operations"));
            assertEquals("My operations", objectMapper.readTree(get(client, WORKSPACES).body()).get(0).get("name").asText());
            assertEquals(404, rename(otherClient, first.workspaceId(), "Not mine"));
            jdbc.update("INSERT INTO workspace_members (id, workspace_id, user_id, role, joined_at) VALUES (?, ?, ?, 'ADMIN', now())",
                    membership, first.workspaceId(), second.userId());
            assertEquals(403, rename(otherClient, first.workspaceId(), "Not mine"));
            String deletePath = "/api/v1/account/delete";
            assertEquals(400, post(client, deletePath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.Deletion(PASSWORD, "WRONG")), csrf(client)).statusCode());
            assertEquals(409, post(client, deletePath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.Deletion(PASSWORD, "DELETE")), csrf(client)).statusCode());
            assertEquals(200, get(client, ME).statusCode());
            jdbc.update("DELETE FROM workspace_members WHERE id = ?", membership);
            assertEquals(204, post(client, deletePath, JSON, objectMapper.writeValueAsString(
                    new AccountManagementApi.Deletion(PASSWORD, "DELETE")), csrf(client)).statusCode());
            assertEquals(401, get(client, ME).statusCode());
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM users WHERE id = ?", Integer.class, first.userId()));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM workspaces WHERE id = ?", Integer.class, first.workspaceId()));
            assertEquals(200, get(otherClient, ME).statusCode());
        } finally {
            jdbc.update("DELETE FROM workspace_members WHERE id = ?", membership);
            cleanAccount(first);
            cleanAccount(second);
        }
    }

    private HttpClient accountClient() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
    }

    private void login(HttpClient client, String identifier, String password) throws Exception {
        assertEquals(204, post(client, LOGIN, FORM, loginBody(identifier, password), csrf(client)).statusCode());
    }

    private int rename(HttpClient client, UUID workspace, String name) throws Exception {
        var request = request("/api/v1/workspaces/name").header("Content-Type", JSON)
            .header("X-CSRF-TOKEN", csrf(client)).header("X-Workspace-Id", workspace.toString())
            .PUT(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(new AccountManagementApi.WorkspaceName(name)))).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private void cleanAccount(RegistrationResponse account) {
        jdbc.update("DELETE FROM spring_session WHERE principal_name = ?", account.username());
        jdbc.update("DELETE FROM workspaces WHERE id = ?", account.workspaceId());
        jdbc.update("DELETE FROM users WHERE id = ?", account.userId());
    }

    private String csrf(HttpClient client) throws Exception {
        var response = get(client, "/api/v1/auth/csrf");
        assertEquals(200, response.statusCode());
        return objectMapper.readTree(response.body()).get("token").asText();
    }

    private String sessionCookie(CookieManager cookies) {
        return cookies.getCookieStore().getCookies().stream()
            .filter(cookie -> "OPSPILOT_SESSION".equals(cookie.getName()))
            .findFirst().orElseThrow().getValue();
    }

    private String loginBody(String identifier, String password) {
        return "identifier=" + URLEncoder.encode(identifier, StandardCharsets.UTF_8)
            + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(HttpClient client, String path, String type,
            String body, String token) throws Exception {
        var builder = request(path).header("Content-Type", type);
        if (token != null) {
            builder.header("X-CSRF-TOKEN", token);
        }
        return client.send(builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .timeout(Duration.ofSeconds(15));
    }
}
