package com.opspilot.intelligence;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.opspilot.identity.WorkspaceAccess;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Independent transactions exercise the real singleton lock; no provider requests. */
@SpringBootTest(properties = {"opspilot.monitoring.enabled=false", "OPSPILOT_INTELLIGENCE_ENABLED=false", "OPSPILOT_AI_ENABLED=false"})
class HybridReservationConcurrencyTest {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final WorkspaceAccess access;
    private final ObjectMapper json;

    @Autowired
    HybridReservationConcurrencyTest(JdbcTemplate jdbc, PlatformTransactionManager manager, WorkspaceAccess access, ObjectMapper json) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(manager); this.access = access; this.json = json;
    }

    @Test void simultaneousReservationsCannotBothAcquireTheGlobalSlot() throws Exception {
        assumeTrue(Boolean.FALSE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM ai_usage WHERE status = 'RUNNING' OR usage_day = (clock_timestamp() AT TIME ZONE 'UTC')::date)
                """, Boolean.class)), "Requires an unused daily test ledger; no existing usage is deleted");
        UUID user = UUID.randomUUID();
        UUID workspace = UUID.randomUUID();
        try {
            var reports = Objects.requireNonNull(tx.execute(status -> {
                jdbc.update("INSERT INTO users(id,username,email,password_hash,enabled,created_at) VALUES (?, ?, ?, 'test-only', FALSE, clock_timestamp())",
                        user, "quota-" + user, "quota-" + user + "@example.test");
                jdbc.update("INSERT INTO workspaces(id,name,created_by,created_at) VALUES (?, 'Quota test', ?, clock_timestamp())", workspace, user);
                return List.of(fixture(workspace, "Concurrent A"), fixture(workspace, "Concurrent B"));
            }));
            var env = new MockEnvironment();
            env.setProperty("OPSPILOT_INTELLIGENCE_ENABLED", "true");
            env.setProperty("OPSPILOT_AI_ENABLED", "true");
            env.setProperty("OPSPILOT_AI_APPROVED_WORKSPACES", workspace.toString());
            var settings = new HybridSettings(env);
            var firstLedger = new AiBudgetLedger(jdbc, settings, access, json);
            var secondLedger = new AiBudgetLedger(jdbc, settings, access, json);
            var start = new CountDownLatch(1);
            try (var executor = Executors.newFixedThreadPool(2)) {
                var a = executor.submit(() -> {
                    start.await();
                    return tx.execute(status -> firstLedger.reserve(reports.getFirst()));
                });
                var b = executor.submit(() -> {
                    start.await();
                    return tx.execute(status -> secondLedger.reserve(reports.getLast()));
                });
                start.countDown();
                var first = a.get(20, TimeUnit.SECONDS);
                var second = b.get(20, TimeUnit.SECONDS);
                assertTrue((first == null) != (second == null));
                assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM ai_usage WHERE workspace_id = ?", Long.class, workspace).longValue());
                var winner = first == null ? second : first;
                var remaining = first == null ? reports.getFirst() : reports.getLast();
                tx.executeWithoutResult(status -> firstLedger.finish(winner, null, "TEST_FAILURE"));
                assertNotNull(tx.execute(status -> secondLedger.reserve(remaining)));
                assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM ai_usage WHERE workspace_id = ?", Long.class, workspace).longValue());
            }
        } finally {
            tx.executeWithoutResult(status -> {
                jdbc.update("DELETE FROM workspaces WHERE id = ?", workspace);
                jdbc.update("DELETE FROM ai_usage WHERE workspace_id = ?", workspace);
                jdbc.update("DELETE FROM users WHERE id = ?", user);
            });
        }
    }

    private InsightStore.Captured fixture(UUID workspace, String name) {
        UUID service = UUID.randomUUID();
        UUID incident = UUID.randomUUID();
        Instant now = Instant.now();
        Instant configured = now.minusSeconds(7200);
        jdbc.update("""
                INSERT INTO monitored_services(id,workspace_id,name,endpoint,environment,service_type,enabled,created_at)
                VALUES (?, ?, ?, 'https://example.com', 'PRODUCTION', 'API', TRUE, ?)
                """, service, workspace, name, Timestamp.from(configured));
        jdbc.update("""
                INSERT INTO incidents(id,workspace_id,service_id,service_name,severity,status,opened_at)
                VALUES (?, ?, ?, ?, 'HIGH', 'OPEN', ?)
                """, incident, workspace, service, name, Timestamp.from(now.minusSeconds(30)));
        var samples = List.of(sample(1, now.minusSeconds(180)), sample(2, now.minusSeconds(120)), sample(3, now.minusSeconds(60)));
        var insight = RuleEngine.evaluate(new EvidenceSnapshot(new EvidenceSnapshot.Service(service, name, "PRODUCTION", true, true, configured),
                now, new EvidenceSnapshot.SampleWindow(configured, false, samples), true,
                new EvidenceSnapshot.Incident(incident, "OPEN", EvidenceSnapshot.IncidentSeverity.HIGH, now.minusSeconds(30)), null, null, null));
        assertTrue(insight.eligibleForEnrichment());
        Long id = jdbc.queryForObject("""
                INSERT INTO operational_insights(workspace_id,service_id,fingerprint,observed_at,report)
                VALUES (?, ?, ?, ?, CAST(? AS JSONB)) RETURNING id
                """, Long.class, workspace, service, InsightFingerprint.state(insight), Timestamp.from(now), json.writeValueAsString(insight));
        return new InsightStore.Captured(Objects.requireNonNull(id), workspace, insight);
    }
    private static EvidenceSnapshot.Sample sample(long id, Instant when) {
        return new EvidenceSnapshot.Sample(id, when, false, 503, 120, 1, null, EvidenceSnapshot.Failure.HTTP_STATUS);
    }
}
