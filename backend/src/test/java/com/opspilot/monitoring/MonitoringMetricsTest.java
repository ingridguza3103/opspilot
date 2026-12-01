
package com.opspilot.monitoring;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

@SpringBootTest
@Transactional
class MonitoringMetricsTest {
    private final JdbcTemplate jdbc;

    @Autowired
    MonitoringMetricsTest(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Test
    void exportsBoundedRollingWindowWithoutTenantLabels() {
        jdbc.update("DELETE FROM monitoring_samples");
        jdbc.update("INSERT INTO monitoring_samples(target_key, healthy, latency_ms, adaptive, manual, attempts, recovery_ms) VALUES ('EXAMPLE', TRUE, 125, TRUE, FALSE, 1, NULL), ('EXAMPLE', TRUE, 50, TRUE, TRUE, 2, 30000)");

        var registry = new SimpleMeterRegistry();

        try {
            var metrics = new MonitoringMetrics(jdbc, registry);
            metrics.refresh();

            assertEquals(2.0, registry.get("opspilot.monitoring.window.checks").tag("target", "EXAMPLE").gauge().value());
            assertEquals(3.0, registry.get("opspilot.monitoring.window.attempts").tag("target", "EXAMPLE").gauge().value());
            assertEquals(1.0, registry.get("opspilot.monitoring.window.manual").tag("target", "EXAMPLE").gauge().value());
            assertEquals(0.125, registry.get("opspilot.monitoring.window.mean_latency_seconds").tag("target", "EXAMPLE").gauge().value(), 0.001);
            assertEquals(30.0, registry.get("opspilot.monitoring.window.mean_recovery_seconds").tag("target", "EXAMPLE").gauge().value());
            assertTrue(Double.isNaN(registry.get("opspilot.monitoring.window.mean_latency_seconds").tag("target", "BUDGET").gauge().value()));
            assertTrue(registry.get("opspilot.metrics.snapshot.timestamp.seconds").gauge().value() > 0);
        } finally {
            registry.close();
        }
    }
}
