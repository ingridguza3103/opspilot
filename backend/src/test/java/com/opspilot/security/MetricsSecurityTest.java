package com.opspilot.security;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MetricsSecurityTest {
    @Test
    void requiresAnExplicitStrongOperatorToken() {
        String token = UUID.randomUUID().toString();
        assertTrue(MetricsSecurity.authorized("Bearer " + token, token));
        assertFalse(MetricsSecurity.authorized(null, token));
        assertFalse(MetricsSecurity.authorized("Basic " + token, token));
        assertFalse(MetricsSecurity.authorized("Bearer " + UUID.randomUUID(), token));
        assertFalse(MetricsSecurity.authorized("Bearer short", "short"));
        assertFalse(MetricsSecurity.authorized("Bearer ", ""));
    }
}
