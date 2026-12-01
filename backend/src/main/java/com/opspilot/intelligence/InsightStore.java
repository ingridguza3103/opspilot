package com.opspilot.intelligence;

import com.opspilot.identity.WorkspaceAccess;
import java.security.Principal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class InsightStore {
    static final int BATCH_SIZE = 20;
    private final JdbcTemplate jdbc;
    private final EvidenceCollector collector;
    private final WorkspaceAccess access;
    private final ObjectMapper json;

    public InsightStore(JdbcTemplate jdbc, EvidenceCollector collector, WorkspaceAccess access, ObjectMapper json) {
        this.jdbc = jdbc; this.collector = collector; this.access = access; this.json = json;
    }
    record ServiceKey(UUID workspaceId, UUID serviceId) {}
    record Captured(long id, UUID workspaceId, OperationalInsight insight) {}
    private record Previous(long id, String fingerprint, String report) {}
    public record Enrichment(String status, String provider, String model, String failureCode, JsonNode analysis,
                             Instant startedAt, Instant completedAt) {}
    public record HistoryItem(long id, Instant observedAt, JsonNode report, Enrichment enrichment) {}
    public record History(int page, int pageSize, boolean hasMore, List<HistoryItem> insights) {}

    List<ServiceKey> batch(UUID after) {
        if (after == null) {
            return jdbc.query("SELECT workspace_id, id FROM monitored_services ORDER BY id LIMIT ?",
                    (row, n) -> new ServiceKey(row.getObject(1, UUID.class), row.getObject(2, UUID.class)), BATCH_SIZE);
        }
        return jdbc.query("SELECT workspace_id, id FROM monitored_services WHERE id > ? ORDER BY id LIMIT ?",
                (row, n) -> new ServiceKey(row.getObject(1, UUID.class), row.getObject(2, UUID.class)), after, BATCH_SIZE);
    }

    /** Transaction commits the deterministic report before any provider call is possible. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    // READ COMMITTED: after acquiring the registration lock, see the last writer's committed report.
    public Captured capture(ServiceKey key) {
        var locked = jdbc.queryForList("SELECT id FROM monitored_services WHERE workspace_id = ? AND id = ? FOR UPDATE",
                UUID.class, key.workspaceId(), key.serviceId());
        if (locked.isEmpty()) return null;
        var insight = collector.forService(key.workspaceId(), key.serviceId(), Instant.now());
        if (insight == null) return null;
        String fingerprint = InsightFingerprint.state(insight);
        var previous = jdbc.query("""
                SELECT id, fingerprint, report::text FROM operational_insights WHERE workspace_id = ? AND service_id = ?
                ORDER BY id DESC LIMIT 1
                """, (row, n) -> new Previous(row.getLong(1), row.getString(2), row.getString(3)), key.workspaceId(), key.serviceId());
        if (!previous.isEmpty() && previous.getFirst().fingerprint().equals(fingerprint)) {
            return new Captured(previous.getFirst().id(), key.workspaceId(), json.readValue(previous.getFirst().report(), OperationalInsight.class));
        }
        Long id = jdbc.queryForObject("""
                INSERT INTO operational_insights(workspace_id, service_id, fingerprint, observed_at, report)
                VALUES (?, ?, ?, ?, CAST(? AS JSONB)) RETURNING id
                """, Long.class, key.workspaceId(), key.serviceId(), fingerprint, Timestamp.from(insight.observedAt()), json.writeValueAsString(insight));
        return new Captured(java.util.Objects.requireNonNull(id), key.workspaceId(), insight);
    }

    @Transactional(readOnly = true)
    public History history(UUID workspace, Principal principal, int page) {
        access.require(workspace, principal, false);
        if (page < 0 || page > 10000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid insight page");
        var rows = jdbc.query("""
                SELECT i.id, i.observed_at, i.report::text AS report, u.status, u.provider, u.model, u.failure_code,
                    e.analysis::text AS analysis, u.started_at, u.completed_at
                FROM operational_insights i LEFT JOIN ai_enrichments e ON e.insight_id = i.id
                LEFT JOIN ai_usage u ON u.id = e.id
                WHERE i.workspace_id = ? ORDER BY i.id DESC LIMIT ? OFFSET ?
                """, (row, n) -> {
                    String status = row.getString("status");
                    String analysis = row.getString("analysis");
                    Timestamp completed = row.getTimestamp("completed_at");
                    Enrichment enrichment = status == null ? null : new Enrichment(status, row.getString("provider"),
                            row.getString("model"), row.getString("failure_code"), analysis == null ? null : json.readTree(analysis),
                            row.getTimestamp("started_at").toInstant(), completed == null ? null : completed.toInstant());
                    return new HistoryItem(row.getLong("id"), row.getTimestamp("observed_at").toInstant(), json.readTree(row.getString("report")), enrichment);
                }, workspace, BATCH_SIZE + 1, page * BATCH_SIZE);
        return new History(page, BATCH_SIZE, rows.size() > BATCH_SIZE, rows.stream().limit(BATCH_SIZE).toList());
    }

    /** Bound cleanup work; retain current report even when no new state transition occurs. */
    void prune() {
        jdbc.update("""
                DELETE FROM operational_insights WHERE id IN (
                    SELECT old.id FROM operational_insights old
                    WHERE old.created_at < clock_timestamp() - INTERVAL '30 days'
                    AND EXISTS (SELECT 1 FROM operational_insights newer WHERE newer.service_id = old.service_id AND newer.id > old.id)
                    ORDER BY old.created_at LIMIT 1000)
                """);
    }
}
