package com.opspilot.intelligence;

import com.opspilot.ai.AiResponse;
import com.opspilot.identity.WorkspaceAccess;
import java.security.Principal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Each attempt is charged before inference; no external I/O inside these transactions. */
@Service
public class AiBudgetLedger {
    private static final String SUCCEEDED = "SUCCEEDED";
    private static final String FAILED = "FAILED";
    private final JdbcTemplate jdbc;
    private final HybridSettings settings;
    private final WorkspaceAccess access;
    private final ObjectMapper json;

    public AiBudgetLedger(JdbcTemplate jdbc, HybridSettings settings, WorkspaceAccess access, ObjectMapper json) {
        this.jdbc = jdbc; this.settings = settings; this.access = access; this.json = json;
    }

    record Reservation(UUID id) {}
    private record Totals(long globalCount, long workspaceCount, double charged, boolean rateLimited) {}
    public record Usage(boolean automationEnabled, boolean workspaceApproved, boolean liveAiEnabled,
                        long workspaceAttempts, int workspaceDailyLimit, Instant resetsAt, String availability) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation reserve(InsightStore.Captured captured) {
        if (!settings.live() || !settings.approved(captured.workspaceId()) || !captured.insight().eligibleForEnrichment()) return null;
        var sample = captured.insight().facts().latestSample();
        var incident = captured.insight().facts().activeIncident();
        if (sample == null || incident == null || sample.checkedAt().isBefore(Instant.now().minus(RuleEngine.STALE_AFTER))) return null;
        lock();
        expireLocked();
        // Serialize in-flight attempts across instances and across UTC midnight.
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM ai_usage WHERE status = 'RUNNING')", Boolean.class))) return null;
        LocalDate day = today();
        Totals totals = totals(day, captured.workspaceId());
        if (totals.rateLimited() || totals.globalCount() >= settings.globalLimit() || totals.workspaceCount() >= settings.workspaceLimit()
                || totals.charged() + HybridSettings.RESERVATION > settings.neuronLimit()) return null;
        // Coordinate with capture, service updates and deletion. Recheck after acquiring the row lock.
        var service = jdbc.queryForList("SELECT id FROM monitored_services WHERE workspace_id = ? AND id = ? AND enabled FOR UPDATE",
                UUID.class, captured.workspaceId(), captured.insight().serviceId());
        if (service.isEmpty()) return null;
        // Only a current persisted report can initiate enrichment; deletion or replacement invalidates it.
        var eligible = jdbc.queryForList("""
                SELECT i.id FROM operational_insights i JOIN monitored_services s ON s.id = i.service_id AND s.workspace_id = i.workspace_id
                WHERE i.id = ? AND i.workspace_id = ? AND i.service_id = ? AND s.enabled
                AND NOT EXISTS (SELECT 1 FROM operational_insights newer WHERE newer.service_id = i.service_id AND newer.id > i.id)
                AND NOT EXISTS (SELECT 1 FROM ai_enrichments e WHERE e.insight_id = i.id)
                AND NOT EXISTS (SELECT 1 FROM operational_events event WHERE event.workspace_id = i.workspace_id
                    AND event.service_id = i.service_id AND event.event_type = 'SERVICE_UPDATED' AND event.created_at > i.observed_at)
                AND EXISTS (SELECT 1 FROM incidents n WHERE n.workspace_id = i.workspace_id AND n.service_id = i.service_id
                    AND n.id = ? AND n.status <> 'RESOLVED' AND n.severity = ?)
                """, Long.class, captured.id(), captured.workspaceId(), captured.insight().serviceId(), incident.id(), incident.severity().name());
        if (eligible.isEmpty()) return null;
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO ai_usage(id, workspace_id, service_id, fingerprint, provider, model, usage_day, status,
                    reserved_neurons, charged_neurons, lease_until)
                VALUES (?, ?, ?, ?, 'cloudflare', ?, ?, 'RUNNING', ?, ?, clock_timestamp() + INTERVAL '5 minutes')
                ON CONFLICT (workspace_id, service_id, fingerprint) DO NOTHING
                """, id, captured.workspaceId(), captured.insight().serviceId(), InsightFingerprint.enrichment(captured.insight()),
                HybridSettings.MODEL, day, HybridSettings.RESERVATION, HybridSettings.RESERVATION);
        if (inserted == 0) return null;
        jdbc.update("INSERT INTO ai_enrichments(id, insight_id) VALUES (?, ?)", id, captured.id());
        return new Reservation(id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void finish(Reservation reservation, AiResponse response, String failure) {
        lock();
        expireLocked();
        boolean success = response != null && failure == null && response.analysis() != null
                && "cloudflare".equals(response.provider()) && HybridSettings.MODEL.equals(response.model());
        String failureCode = success ? null : failure == null ? "INVALID_RESPONSE" : failure;
        var usage = response == null ? null : response.usage();
        Double reported = usage == null ? null : usage.neurons();
        // A missing usage value, failed response or timeout keeps the full reservation charged.
        double charged = success && reported != null && Double.isFinite(reported) && reported > 0
                ? reported : HybridSettings.RESERVATION;
        int updated = jdbc.update("""
                UPDATE ai_usage SET status = ?, charged_neurons = ?, reported_neurons = ?, input_tokens = ?, output_tokens = ?,
                    latency_ms = ?, failure_code = ?, completed_at = clock_timestamp()
                WHERE id = ? AND status = 'RUNNING'
                """, success ? SUCCEEDED : FAILED, charged, reported, usage == null ? null : usage.inputTokens(),
                usage == null ? null : usage.outputTokens(), response == null ? null : response.latencyMs(), failureCode, reservation.id());
        if (updated == 1 && success) {
            jdbc.update("UPDATE ai_enrichments SET analysis = CAST(? AS JSONB) WHERE id = ?",
                    json.writeValueAsString(response.analysis()), reservation.id());
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void expire() { lock(); expireLocked(); }

    private void expireLocked() {
        jdbc.update("""
                UPDATE ai_usage SET status = 'FAILED', failure_code = 'LEASE_EXPIRED', completed_at = clock_timestamp()
                WHERE status = 'RUNNING' AND lease_until <= clock_timestamp()
                """);
    }
    private void lock() {
        jdbc.queryForObject("SELECT id FROM ai_budget_lock WHERE id = 1 FOR UPDATE", Integer.class);
    }
    private LocalDate today() {
        return jdbc.queryForObject("SELECT (clock_timestamp() AT TIME ZONE 'UTC')::date", LocalDate.class);
    }
    private Totals totals(LocalDate day, UUID workspace) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS global_count, COUNT(*) FILTER (WHERE workspace_id = ?) AS workspace_count,
                    COALESCE(SUM(charged_neurons), 0) AS charged,
                    COALESCE(BOOL_OR(failure_code = 'RATE_LIMIT'), FALSE) AS rate_limited
                FROM ai_usage WHERE usage_day = ?
                """, (row, n) -> new Totals(row.getLong(1), row.getLong(2), row.getDouble(3), row.getBoolean(4)), workspace, day);
    }

    @Transactional(readOnly = true)
    public Usage usage(UUID workspace, Principal principal) {
        access.require(workspace, principal, false);
        LocalDate day = today();
        Totals totals = totals(day, workspace);
        boolean approved = settings.approved(workspace);
        boolean live = approved && settings.live();
        String availability = !live ? "DISABLED" : totals.rateLimited() ? "PROVIDER_RATE_LIMIT"
                : totals.workspaceCount() >= settings.workspaceLimit() ? "WORKSPACE_LIMIT"
                : totals.globalCount() >= settings.globalLimit() || totals.charged() + HybridSettings.RESERVATION > settings.neuronLimit()
                    ? "GLOBAL_LIMIT" : "AVAILABLE";
        return new Usage(settings.enabled(), approved, live, totals.workspaceCount(), settings.workspaceLimit(),
                day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC), availability);
    }
}
