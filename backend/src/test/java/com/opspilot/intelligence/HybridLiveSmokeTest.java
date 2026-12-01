package com.opspilot.intelligence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.opspilot.ai.AiProviderException;
import com.opspilot.ai.AiProviderGateway;
import com.opspilot.ai.AiResponse;
import com.opspilot.identity.WorkspaceAccess;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Explicit local opt-in only. Uses one real provider attempt and keeps its durable ledger. */
@EnabledIfEnvironmentVariable(named = "OPSPILOT_LIVE_AI_SMOKE", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:5434/opspilot_ai_smoke",
        "opspilot.monitoring.enabled=false", "OPSPILOT_INTELLIGENCE_ENABLED=false",
        "OPSPILOT_AI_ENABLED=true", "OPSPILOT_AI_PROVIDER=cloudflare",
        "OPSPILOT_AI_CLOUDFLARE_MODEL=@cf/openai/gpt-oss-120b", "OPSPILOT_AI_MAX_OUTPUT_TOKENS=1536",
        "OPSPILOT_AI_TIMEOUT_SECONDS=45", "OPSPILOT_AI_OPENROUTER_ENABLED=false"})
class HybridLiveSmokeTest {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final WorkspaceAccess access;
    private final ObjectMapper json;
    private final AiProviderGateway gateway;

    @Autowired
    HybridLiveSmokeTest(JdbcTemplate jdbc, PlatformTransactionManager manager, WorkspaceAccess access,
                        ObjectMapper json, AiProviderGateway gateway) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(manager); this.access = access;
        this.json = json; this.gateway = gateway;
    }

    @Test void enrichOneSyntheticIncidentUsingActualCloudflare() {
        assertEquals("opspilot_ai_smoke", jdbc.queryForObject("SELECT current_database()", String.class));
        // Never repeat a paid/free provider attempt accidentally, including after failed tests or restarts.
        assertEquals(0L, count("SELECT COUNT(*) FROM ai_usage"), "Inspect the existing smoke ledger instead of rerunning");
        assertEquals(0L, count("SELECT COUNT(*) FROM monitored_services"), "Use a fresh dedicated smoke database");
        UUID workspace = UUID.randomUUID();
        var store = new InsightStore(jdbc, new EvidenceCollector(jdbc, access, true), access, json);
        var captured = Objects.requireNonNull(tx.execute(status -> {
            var key = fixture(workspace);
            return store.capture(key);
        }));
        assertTrue(captured.insight().eligibleForEnrichment());
        assertEquals(1L, count("SELECT COUNT(*) FROM operational_insights"));
        var request = HybridIntelligenceWorker.requestFor(captured.insight());
        assertNotNull(request);
        var env = new MockEnvironment();
        env.setProperty("OPSPILOT_INTELLIGENCE_ENABLED", "true");
        env.setProperty("OPSPILOT_AI_ENABLED", "true");
        env.setProperty("OPSPILOT_AI_APPROVED_WORKSPACES", workspace.toString());
        env.setProperty("OPSPILOT_AI_GLOBAL_DAILY_LIMIT", "1");
        env.setProperty("OPSPILOT_AI_WORKSPACE_DAILY_LIMIT", "1");
        env.setProperty("OPSPILOT_AI_DAILY_NEURON_BUDGET", "500");
        var ledger = new AiBudgetLedger(jdbc, new HybridSettings(env), access, json);
        var reservation = tx.execute(status -> ledger.reserve(captured));
        assertNotNull(reservation);
        assertEquals(1L, count("SELECT COUNT(*) FROM ai_usage WHERE status = 'RUNNING' AND charged_neurons = 500"));
        // Commit the reservation before external I/O. No scheduling or real health probes in this test.
        AiResponse response = null;
        String failure = null;
        try {
            response = gateway.complete(request);
        } catch (AiProviderException exception) {
            failure = exception.kind().name();
        } catch (RuntimeException exception) {
            failure = "INTERNAL_ERROR";
        }
        final AiResponse completed = response;
        final String failureCode = failure;
        tx.executeWithoutResult(status -> ledger.finish(reservation, completed, failureCode));
        assertEquals(1L, count("SELECT COUNT(*) FROM operational_insights"));
        assertEquals(1L, count("SELECT COUNT(*) FROM ai_usage"));
        var duplicate = tx.execute(status -> ledger.reserve(captured));
        assertNull(duplicate);
        assertNull(failureCode, "Provider did not produce an accepted response; inspect the retained usage ledger");
        assertEquals(1L, count("SELECT COUNT(*) FROM ai_usage WHERE status = 'SUCCEEDED'"));
        assertEquals(1L, count("SELECT COUNT(*) FROM ai_enrichments WHERE analysis IS NOT NULL"));
    }

    private long count(String sql) { return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class)); }

    private InsightStore.ServiceKey fixture(UUID workspace) {
        UUID user = UUID.randomUUID();
        UUID service = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO users(id,username,email,password_hash,enabled,created_at) VALUES (?, ?, ?, 'test-only', FALSE, CURRENT_TIMESTAMP)",
                user, "smoke-" + user, "smoke-" + user + "@example.test");
        jdbc.update("INSERT INTO workspaces(id,name,created_by,created_at) VALUES (?, 'Synthetic AI smoke', ?, CURRENT_TIMESTAMP)", workspace, user);
        jdbc.update("""
                INSERT INTO monitored_services(id,workspace_id,name,endpoint,environment,service_type,enabled,created_at)
                VALUES (?, ?, 'Synthetic smoke service', 'https://example.com', 'PRODUCTION', 'API', TRUE, ?)
                """, service, workspace, Timestamp.from(now.minusSeconds(7200)));
        for (int i = 3; i >= 1; i--) {
            jdbc.update("""
                    INSERT INTO monitoring_samples(target_key,checked_at,healthy,http_status,latency_ms,adaptive,manual,attempts,failure_reason)
                    VALUES ('EXAMPLE', ?, FALSE, 503, 120, TRUE, FALSE, 1, 'HTTP_STATUS')
                    """, Timestamp.from(now.minusSeconds(i * 60L)));
        }
        jdbc.update("""
                INSERT INTO incidents(id,workspace_id,service_id,service_name,severity,status,opened_at)
                VALUES (?, ?, ?, 'Synthetic smoke service', 'HIGH', 'OPEN', ?)
                """, UUID.randomUUID(), workspace, service, Timestamp.from(now.minusSeconds(30)));
        return new InsightStore.ServiceKey(workspace, service);
    }
}
