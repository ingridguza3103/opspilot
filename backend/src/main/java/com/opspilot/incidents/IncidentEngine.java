package com.opspilot.incidents;

import com.opspilot.operations.OperationalEvents;
import com.opspilot.operations.OperationalEvents.Type;

import com.opspilot.monitoring.MonitoringTarget;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class IncidentEngine {
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final OperationalEvents events;

    IncidentEngine(JdbcTemplate jdbc, @Value("${opspilot.monitoring.enabled:false}") boolean enabled, OperationalEvents events) {
        this.jdbc = jdbc;
        this.enabled = enabled;
        this.events = events;
    }

    private record Sample(UUID service, UUID workspace, String name, String endpoint, long sample, boolean healthy) {}

    @Scheduled(initialDelay = 45_000, fixedDelay = 60_000)
    @Transactional
    public void evaluate() {
        if (!enabled) return;
        // Transaction-scoped lock prevents overlapping rolling-deployment evaluators.
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(517042)", Boolean.class))) return;
        for (var target : MonitoringTarget.values()) {
            var samples = jdbc.query("""
                    SELECT s.id, s.workspace_id, s.name, s.endpoint, m.id AS sample_id, m.healthy
                    FROM monitored_services s
                    LEFT JOIN incident_rules r ON r.service_id = s.id
                    JOIN monitoring_samples m ON m.target_key = ? AND m.adaptive AND NOT m.manual
                        AND m.id > COALESCE(r.last_sample_id, 0)
                        AND m.checked_at >= s.created_at
                        AND m.checked_at >= CURRENT_TIMESTAMP - INTERVAL '90 minutes'
                    WHERE s.enabled AND s.endpoint = ?
                    ORDER BY s.id, m.id FOR UPDATE OF s
                    """, (row, n) -> new Sample(row.getObject("id", UUID.class), row.getObject("workspace_id", UUID.class),
                    row.getString("name"), row.getString("endpoint"), row.getLong("sample_id"), row.getBoolean("healthy")),
                    target.name(), target.endpoint());
            samples.forEach(this::process);
        }
    }

    private void process(Sample sample) {
        jdbc.update("INSERT INTO incident_rules(service_id) VALUES (?) ON CONFLICT DO NOTHING", sample.service());
        var rules = jdbc.query("""
                UPDATE incident_rules SET last_sample_id = ?, last_endpoint = ?, failure_streak = CASE
                    WHEN ? THEN 0 WHEN last_endpoint IS DISTINCT FROM ? THEN 1 ELSE LEAST(failure_streak + 1, 10) END
                WHERE service_id = ? AND enabled AND last_sample_id < ?
                RETURNING failure_streak, failure_threshold, severity
                """, (row, n) -> new Rule(row.getInt(1), row.getInt(2), row.getString(3)),
                sample.sample(), sample.endpoint(), sample.healthy(), sample.endpoint(), sample.service(), sample.sample());
        if (rules.isEmpty()) return;
        Rule rule = rules.getFirst();
        if (sample.healthy()) {
            var resolved = jdbc.query("""
                    UPDATE incidents SET status = 'RESOLVED', resolved_at = CURRENT_TIMESTAMP
                    WHERE service_id = ? AND status <> 'RESOLVED' RETURNING id
                    """, (row, n) -> row.getObject(1, UUID.class), sample.service());
            resolved.forEach(id -> {
                alert(id, "RESOLVED");
                events.record(sample.workspace(), sample.service(), null, Type.INCIDENT_RESOLVED, sample.name(), "Recovered on scheduled monitoring check");
            });
        } else if (rule.streak() >= rule.threshold()) {
            UUID id = UUID.randomUUID();
            int inserted = jdbc.update("""
                    INSERT INTO incidents(id, workspace_id, service_id, service_name, severity, status)
                    VALUES (?, ?, ?, ?, ?, 'OPEN') ON CONFLICT DO NOTHING
                    """, id, sample.workspace(), sample.service(), sample.name(), rule.severity());
            if (inserted == 1) {
                alert(id, "OPENED");
                events.record(sample.workspace(), sample.service(), null, Type.INCIDENT_OPENED, sample.name(),
                        "Confirmed scheduled failures: " + rule.streak() + " · " + rule.severity());
            }
        }
    }

    private record Rule(int streak, int threshold, String severity) {}

    private void alert(UUID incident, String kind) {
        jdbc.update("INSERT INTO incident_alerts(incident_id, kind) VALUES (?, ?)", incident, kind);
    }
}
