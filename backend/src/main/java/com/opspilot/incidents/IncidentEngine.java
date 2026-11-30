package com.opspilot.incidents;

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

    IncidentEngine(JdbcTemplate jdbc, @Value("${opspilot.monitoring.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    private record Sample(UUID service, UUID workspace, String name, String endpoint, long sample, boolean healthy) {}

    @Scheduled(initialDelay = 45_000, fixedDelay = 60_000)
    @Transactional
    public void evaluate() {
        if (!enabled) return;
        // Transaction-scoped lock prevents overlapping rolling-deployment evaluators.
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(517042)", Boolean.class))) return;
        var samples = jdbc.query("""
                SELECT s.id, s.workspace_id, s.name, s.endpoint, m.id AS sample_id, m.healthy
                FROM monitored_services s JOIN LATERAL (
                    SELECT id, healthy FROM monitoring_samples
                    WHERE target_key = CASE s.endpoint
                        WHEN 'https://p01--opspilot--czph5fkhvykv.code.run/actuator/health' THEN 'OPSPILOT'
                        WHEN 'https://api.github.com' THEN 'GITHUB'
                        WHEN 'https://example.com' THEN 'EXAMPLE'
                        WHEN 'https://budget-assistant-p1y3.onrender.com/api/ready' THEN 'BUDGET'
                        WHEN 'https://calorie-tracker-e6b4.onrender.com/api/ready' THEN 'CALORIE' END
                    AND adaptive
                    AND checked_at >= s.created_at
                    AND checked_at >= CURRENT_TIMESTAMP - INTERVAL '90 minutes'
                    ORDER BY checked_at DESC, id DESC LIMIT 1
                ) m ON TRUE WHERE s.enabled
                ORDER BY s.id FOR UPDATE OF s
                """, (row, n) -> new Sample(row.getObject("id", UUID.class), row.getObject("workspace_id", UUID.class),
                row.getString("name"), row.getString("endpoint"), row.getLong("sample_id"), row.getBoolean("healthy")));
        samples.forEach(this::process);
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
            resolved.forEach(id -> alert(id, "RESOLVED"));
        } else if (rule.streak() >= rule.threshold()) {
            UUID id = UUID.randomUUID();
            int inserted = jdbc.update("""
                    INSERT INTO incidents(id, workspace_id, service_id, service_name, severity, status)
                    VALUES (?, ?, ?, ?, ?, 'OPEN') ON CONFLICT DO NOTHING
                    """, id, sample.workspace(), sample.service(), sample.name(), rule.severity());
            if (inserted == 1) alert(id, "OPENED");
        }
    }

    private record Rule(int streak, int threshold, String severity) {}

    private void alert(UUID incident, String kind) {
        jdbc.update("INSERT INTO incident_alerts(incident_id, kind) VALUES (?, ?)", incident, kind);
    }
}
