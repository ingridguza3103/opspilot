package com.opspilot.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AuthenticationRateLimitFilterTest {
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String REGISTER = "/api/v1/auth/register";
    private final AtomicLong clock = new AtomicLong();
    private final AuthenticationRateLimitFilter filter =
        new AuthenticationRateLimitFilter(clock::get);

    @Test
    void limitsLoginAndRegistrationIndependently() throws Exception {
        for (int i = 0; i < 30; i++) {
            assertEquals(204, request("POST", LOGIN).getStatus());
        }
        var blocked = request("POST", LOGIN);
        assertEquals(429, blocked.getStatus());
        assertEquals("60", blocked.getHeader("Retry-After"));
        assertEquals("no-store", blocked.getHeader("Cache-Control"));
        for (int i = 0; i < 10; i++) {
            assertEquals(204, request("POST", REGISTER).getStatus());
        }
        assertEquals(429, request("POST", REGISTER).getStatus());
        assertEquals(204, request("GET", "/actuator/health").getStatus());
        assertEquals(204, request("GET", LOGIN).getStatus());
        assertEquals(204, request("POST", "/api/v1/auth/logout").getStatus());
    }

    @Test
    void permitsRequestsAgainAfterWindowExpires() throws Exception {
        for (int i = 0; i < 30; i++) {
            request("POST", LOGIN);
        }
        clock.addAndGet(Duration.ofSeconds(59).toNanos());
        assertEquals("1", request("POST", LOGIN).getHeader("Retry-After"));
        clock.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(204, request("POST", LOGIN).getStatus());
    }

    @Test
    void boundsWebhookRequestsIndependently() throws Exception {
        String path = "/api/v1/webhooks/github/" + java.util.UUID.randomUUID();
        for (int i = 0; i < 60; i++) assertEquals(204, request("POST", path).getStatus());
        assertEquals(429, request("POST", path).getStatus());
        assertEquals(204, request("POST", LOGIN).getStatus());
    }

    @Test
    void boundsCredentialChangesIndependently() throws Exception {
        for (int i = 0; i < 12; i++) assertEquals(204, request("POST", "/api/v1/account/password").getStatus());
        assertEquals(429, request("POST", "/api/v1/account/delete").getStatus());
        assertEquals(204, request("POST", LOGIN).getStatus());
        clock.addAndGet(Duration.ofMinutes(1).toNanos());
        assertEquals(204, request("POST", "/api/v1/account/email").getStatus());
    }

    private MockHttpServletResponse request(String method, String path) throws Exception {
        var request = new MockHttpServletRequest(method, path);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) ->
            ((jakarta.servlet.http.HttpServletResponse) res).setStatus(204));
        return response;
    }
}
