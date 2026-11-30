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
