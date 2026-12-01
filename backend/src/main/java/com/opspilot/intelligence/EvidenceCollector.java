package com.opspilot.intelligence;

import com.opspilot.identity.WorkspaceAccess;
import com.opspilot.monitoring.MonitoringTarget;
import com.opspilot.intelligence.EvidenceSnapshot.Failure;
import com.opspilot.intelligence.EvidenceSnapshot.IncidentSeverity;
import com.opspilot.intelligence.EvidenceSnapshot.ReleaseKind;
import com.opspilot.intelligence.EvidenceSnapshot.ReleaseSource;
import com.opspilot.intelligence.EvidenceSnapshot.ReleaseStatus;
import java.security.Principal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Only workspace-authorized current registrations can select shared approved-endpoint samples. */
@Service
public class EvidenceCollector {
    private static final int PAGE_SIZE = 20;
    private static final int MAX_SAMPLES = 100;
    private final JdbcTemplate jdbc;
    private final WorkspaceAccess access;
    private final boolean schedulerEnabled;

    public EvidenceCollector(JdbcTemplate jdbc, WorkspaceAccess access,
            @Value("${opspilot.monitoring.enabled:false}") boolean schedulerEnabled) {
        this.jdbc = jdbc;
        this.access = access;
        this.schedulerEnabled = schedulerEnabled;
    }

    public record Summary(Instant observedAt, int page, int pageSize, boolean hasMore, List<OperationalInsight> services) {
        public Summary { services = List.copyOf(services); }
    }
    private record Registration(UUID id, String name, String environment, String endpoint, boolean enabled, Instant configuredAt) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary summary(UUID workspace, Principal principal, int page) {
        access.require(workspace, principal, false);
        if (page < 0 || page > 10000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid insight page");
        Instant now = Instant.now();
        var registrations = jdbc.query("""
                SELECT s.id, s.name, s.environment, s.endpoint, s.enabled,
                    GREATEST(s.created_at, COALESCE((SELECT MAX(e.created_at) FROM operational_events e
                        WHERE e.workspace_id = s.workspace_id AND e.service_id = s.id AND e.event_type = 'SERVICE_UPDATED'), s.created_at)) AS configured_at
                FROM monitored_services s WHERE s.workspace_id = ? ORDER BY s.name, s.id LIMIT ? OFFSET ?
                """, (row, n) -> new Registration(row.getObject("id", UUID.class), row.getString("name"), row.getString("environment"),
                row.getString("endpoint"), row.getBoolean("enabled"), row.getTimestamp("configured_at").toInstant()),
                workspace, PAGE_SIZE + 1, page * PAGE_SIZE);
        var insights = registrations.stream().limit(PAGE_SIZE).map(registration -> RuleEngine.evaluate(collect(workspace, registration, now))).toList();
        return new Summary(now, page, PAGE_SIZE, registrations.size() > PAGE_SIZE, insights);
    }

    /** Internal scheduled capture only; callers must scope by both identifiers and lock the registration. */
    OperationalInsight forService(UUID workspace, UUID service, Instant now) {
        var rows = jdbc.query("""
                SELECT s.id, s.name, s.environment, s.endpoint, s.enabled,
                    GREATEST(s.created_at, COALESCE((SELECT MAX(e.created_at) FROM operational_events e
                        WHERE e.workspace_id = s.workspace_id AND e.service_id = s.id AND e.event_type = 'SERVICE_UPDATED'), s.created_at)) AS configured_at
                FROM monitored_services s WHERE s.workspace_id = ? AND s.id = ?
                """, (row, n) -> new Registration(row.getObject("id", UUID.class), row.getString("name"), row.getString("environment"),
                row.getString("endpoint"), row.getBoolean("enabled"), row.getTimestamp("configured_at").toInstant()), workspace, service);
        return rows.isEmpty() ? null : RuleEngine.evaluate(collect(workspace, rows.getFirst(), now));
    }

    private EvidenceSnapshot collect(UUID workspace, Registration registration, Instant now) {
        Instant from = later(now.minus(24, ChronoUnit.HOURS), registration.configuredAt());
        var target = MonitoringTarget.matching(registration.endpoint());
        var service = new EvidenceSnapshot.Service(registration.id(), registration.name(), registration.environment(),
                registration.enabled(), target.isPresent(), registration.configuredAt());
        var samples = registration.enabled() && target.isPresent() ? samples(target.orElseThrow(), from, now) : List.<EvidenceSnapshot.Sample>of();
        var window = new EvidenceSnapshot.SampleWindow(from, samples.size() > MAX_SAMPLES, samples.stream().limit(MAX_SAMPLES).toList());
        Instant firstFailure = window.firstObservedFailure();
        var preceding = firstFailure == null ? null : deployment(workspace, registration,
                later(registration.configuredAt(), firstFailure.minus(RuleEngine.CORRELATION_WINDOW)), firstFailure, true);
        return new EvidenceSnapshot(service, now, window, schedulerEnabled, incident(workspace, registration.id(), now),
                deployment(workspace, registration, from, now, false), preceding, workflow(workspace, registration.id(), from, now));
    }

    private List<EvidenceSnapshot.Sample> samples(MonitoringTarget target, Instant from, Instant until) {
        return jdbc.query("""
                SELECT id, checked_at, healthy, http_status, latency_ms, attempts, recovery_ms, failure_reason
                FROM monitoring_samples WHERE target_key = ? AND adaptive AND NOT manual AND checked_at >= ? AND checked_at <= ?
                ORDER BY checked_at DESC, id DESC LIMIT ?
                """, (row, n) -> new EvidenceSnapshot.Sample(row.getLong("id"), row.getTimestamp("checked_at").toInstant(),
                row.getBoolean("healthy"), row.getObject("http_status", Integer.class), row.getLong("latency_ms"),
                row.getInt("attempts"), row.getObject("recovery_ms", Long.class), failure(row.getBoolean("healthy"), row.getString("failure_reason"))),
                target.name(), Timestamp.from(from), Timestamp.from(until), MAX_SAMPLES + 1);
    }

    private EvidenceSnapshot.Incident incident(UUID workspace, UUID service, Instant until) {
        return firstOrNull(jdbc.query("""
                SELECT id, status, severity, opened_at FROM incidents
                WHERE workspace_id = ? AND service_id = ? AND status <> 'RESOLVED' AND opened_at <= ?
                ORDER BY opened_at DESC, id LIMIT 1
                """, (row, n) -> new EvidenceSnapshot.Incident(row.getObject("id", UUID.class), row.getString("status"),
                enumOr(IncidentSeverity.class, row.getString("severity"), IncidentSeverity.UNKNOWN), row.getTimestamp("opened_at").toInstant()),
                workspace, service, Timestamp.from(until)));
    }

    private EvidenceSnapshot.Release deployment(UUID workspace, Registration service, Instant from, Instant until, boolean successfulOnly) {
        // Explicit environment match for GitHub; manual records are operator-reported and have no environment field.
        return firstOrNull(jdbc.query("""
                SELECT id, source, status, occurred_at FROM deployment_records
                WHERE workspace_id = ? AND service_id = ? AND kind = 'DEPLOYMENT'
                    AND ((source = 'MANUAL' AND environment IS NULL) OR UPPER(environment) = ?)
                    AND occurred_at >= ? AND occurred_at <= ? AND (NOT ? OR status = 'SUCCESS')
                ORDER BY occurred_at DESC, id LIMIT 1
                """, (row, n) -> release(row, ReleaseKind.DEPLOYMENT, enumOr(ReleaseStatus.class, row.getString("status"), ReleaseStatus.OTHER)),
                workspace, service.id(), service.environment(), Timestamp.from(from), Timestamp.from(until), successfulOnly));
    }

    private EvidenceSnapshot.Release workflow(UUID workspace, UUID service, Instant from, Instant until) {
        return firstOrNull(jdbc.query("""
                SELECT id, source, occurred_at FROM deployment_records
                WHERE workspace_id = ? AND service_id = ? AND kind = 'WORKFLOW' AND status = 'COMPLETED' AND conclusion = 'SUCCESS'
                    AND occurred_at >= ? AND occurred_at <= ? ORDER BY occurred_at DESC, id LIMIT 1
                """, (row, n) -> release(row, ReleaseKind.WORKFLOW, ReleaseStatus.SUCCESS), workspace, service, Timestamp.from(from), Timestamp.from(until)));
    }

    private static EvidenceSnapshot.Release release(ResultSet row, ReleaseKind kind, ReleaseStatus status) throws SQLException {
        return new EvidenceSnapshot.Release(row.getObject("id", UUID.class), kind, ReleaseSource.valueOf(row.getString("source")), status,
                row.getTimestamp("occurred_at").toInstant());
    }

    private static Failure failure(boolean healthy, String value) {
        return healthy ? Failure.NONE : enumOr(Failure.class, value, Failure.UNKNOWN);
    }
    private static <E extends Enum<E>> E enumOr(Class<E> type, String value, E fallback) {
        if (value == null) return fallback;
        try { return Enum.valueOf(type, value); } catch (IllegalArgumentException exception) { return fallback; }
    }
    private static <T> T firstOrNull(List<T> rows) { return rows.isEmpty() ? null : rows.getFirst(); }
    private static Instant later(Instant a, Instant b) { return a.isAfter(b) ? a : b; }
}
