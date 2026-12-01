package com.opspilot.monitoring;

import static org.junit.jupiter.api.Assertions.*;
import com.opspilot.identity.RegistrationRequest;
import com.opspilot.identity.RegistrationService;
import com.opspilot.registry.ServiceRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest
@Transactional
class MonitoringHistoryTest {
    private final JdbcTemplate jdbc;
    private final RegistrationService registration;
    private final ServiceRegistry registry;
    private final MonitoringHistoryApi api;

    @Autowired
    MonitoringHistoryTest(JdbcTemplate jdbc, RegistrationService registration, ServiceRegistry registry, MonitoringHistoryApi api) {
        this.jdbc = jdbc; this.registration = registration; this.registry = registry; this.api = api;
    }

    @Test
    void returnsRealScheduledSamplesWithoutDoubleCountingSharedEndpoints() {
        String username = "test-" + UUID.randomUUID();
        var account = registration.register(new RegistrationRequest(username, username + "@example.test", "ExamplePassword123!"));
        var workspace = account.workspaceId();
        for (String name : java.util.List.of("Example A", "Example B")) {
            registry.create(workspace, () -> username, new ServiceRegistry.ServiceInput(name, "https://example.com", ServiceRegistry.Environment.PRODUCTION, ServiceRegistry.ServiceType.API, true));
        }
        jdbc.update("DELETE FROM monitoring_samples");
        jdbc.update("""
                INSERT INTO monitoring_samples(target_key, healthy, latency_ms, adaptive, manual, attempts)
                VALUES ('EXAMPLE', TRUE, 100, TRUE, FALSE, 1), ('EXAMPLE', FALSE, 500, TRUE, FALSE, 5),
                    ('EXAMPLE', TRUE, 200, TRUE, TRUE, 1), ('GITHUB', TRUE, 100, TRUE, FALSE, 1), ('EXAMPLE', TRUE, 100, FALSE, FALSE, 1)
                """);
        var buckets = api.history(workspace, () -> username).buckets();
        assertEquals(24, buckets.size());
        assertEquals(2, buckets.stream().mapToLong(MonitoringHistoryApi.Bucket::checks).sum());
        assertEquals(1, buckets.stream().mapToLong(MonitoringHistoryApi.Bucket::successful).sum());
        var measured = buckets.stream().filter(bucket -> bucket.checks() > 0).findFirst().orElseThrow();
        assertEquals(100.0, measured.averageLatencyMs());
        assertTrue(buckets.stream().filter(bucket -> bucket.checks() == 0).allMatch(bucket -> bucket.averageLatencyMs() == null));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> api.history(UUID.randomUUID(), () -> username)).getStatusCode());
    }
}
