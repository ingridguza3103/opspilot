package com.opspilot.intelligence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {"opspilot.monitoring.enabled=false", "OPSPILOT_INTELLIGENCE_ENABLED=false", "OPSPILOT_AI_ENABLED=false"})
@Transactional
class IntelligenceMetricsTest {
    private final JdbcTemplate jdbc;

    @Autowired
    IntelligenceMetricsTest(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Test void exportsDailyLedgerAndRecentReportsWithoutTenantLabels() {
        // Rollback-only fixture in the local test database.
        jdbc.update("DELETE FROM ai_enrichments");
        jdbc.update("DELETE FROM ai_usage");
        jdbc.update("DELETE FROM operational_insights");
        var registry = new SimpleMeterRegistry();
        try {
            var metrics = new IntelligenceMetrics(jdbc, registry);
            metrics.refresh();
            assertEquals(0.0, value(registry, "ai.day.attempts"));
            assertTrue(Double.isNaN(value(registry, "ai.day.mean.latency.seconds")));
            UUID user = UUID.randomUUID();
            UUID workspace = UUID.randomUUID();
            UUID service = UUID.randomUUID();
            UUID success = UUID.randomUUID();
            jdbc.update("INSERT INTO users(id,username,email,password_hash,enabled,created_at) VALUES (?, ?, ?, 'test-only', FALSE, CURRENT_TIMESTAMP)",
                    user, "metrics-" + user, "metrics-" + user + "@example.test");
            jdbc.update("INSERT INTO workspaces(id,name,created_by,created_at) VALUES (?, 'Metrics test', ?, CURRENT_TIMESTAMP)", workspace, user);
            jdbc.update("""
                    INSERT INTO monitored_services(id,workspace_id,name,endpoint,environment,service_type,enabled,created_at)
                    VALUES (?, ?, 'Metrics test', 'https://example.com', 'PRODUCTION', 'API', TRUE, CURRENT_TIMESTAMP)
                    """, service, workspace);
            insertUsage(success, workspace, service, "SUCCEEDED", false, 65, 65.0, 2000L);
            insertUsage(UUID.randomUUID(), workspace, service, "FAILED", false, 500, null, null);
            insertUsage(UUID.randomUUID(), workspace, service, "RUNNING", false, 500, null, null);
            insertUsage(UUID.randomUUID(), workspace, service, "SUCCEEDED", true, 50, 50.0, 1000L);
            Long report = insertReport(workspace, service, "PERSISTENT_AMBIGUOUS_FAILURE", false);
            insertReport(workspace, service, "NOT_ELIGIBLE", false);
            insertReport(workspace, service, "NOT_ELIGIBLE", true);
            jdbc.update("INSERT INTO ai_enrichments(id, insight_id) VALUES (?, ?)", success, report);
            metrics.refresh();
            assertEquals(3.0, value(registry, "ai.day.attempts"));
            assertEquals(1.0, value(registry, "ai.day.succeeded"));
            assertEquals(1.0, value(registry, "ai.day.failed"));
            assertEquals(1.0, value(registry, "ai.day.running"));
            assertEquals(1065.0, value(registry, "ai.day.charged.neurons"));
            assertEquals(65.0, value(registry, "ai.day.reported.neurons"));
            assertEquals(400.0, value(registry, "ai.day.input.tokens"));
            assertEquals(500.0, value(registry, "ai.day.output.tokens"));
            assertEquals(2.0, value(registry, "ai.day.mean.latency.seconds"));
            assertEquals(2.0, value(registry, "intelligence.window.reports"));
            assertEquals(1.0, value(registry, "intelligence.window.eligible"));
            assertEquals(1.0, value(registry, "intelligence.window.without.attempt"));
            assertTrue(value(registry, "intelligence.snapshot.timestamp.seconds") > 0);
            assertTrue(registry.getMeters().stream().allMatch(meter -> meter.getId().getTags().isEmpty()));
        } finally { registry.close(); }
    }

    private static double value(SimpleMeterRegistry registry, String name) {
        return registry.get("opspilot." + name).gauge().value();
    }

    private void insertUsage(UUID id, UUID workspace, UUID service, String status, boolean yesterday,
                             int charged, Double reported, Long latency) {
        jdbc.update("""
                INSERT INTO ai_usage(id,workspace_id,service_id,fingerprint,provider,model,usage_day,status,
                    reserved_neurons,charged_neurons,reported_neurons,input_tokens,output_tokens,latency_ms,lease_until)
                VALUES (?, ?, ?, ?, 'cloudflare', ?, (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')::date - ?, ?,
                    500, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP + INTERVAL '5 minutes')
                """, id, workspace, service, id.toString(), HybridSettings.MODEL, yesterday ? 1 : 0, status,
                charged, reported, reported == null ? null : 400L, reported == null ? null : 500L, latency);
    }

    private Long insertReport(UUID workspace, UUID service, String reason, boolean old) {
        return jdbc.queryForObject("""
                INSERT INTO operational_insights(workspace_id,service_id,fingerprint,observed_at,created_at,report)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP - (? * INTERVAL '1 hour'),
                    jsonb_build_object('enrichmentReason', CAST(? AS TEXT))) RETURNING id
                """, Long.class, workspace, service, UUID.randomUUID().toString(), old ? 25 : 0, reason);
    }
}
