package com.opspilot.monitoring;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class MonitoringEngine {
    private final JdbcTemplate jdbc;
    private final MonitoringProbe probe;
    private final boolean enabled;

    MonitoringEngine(JdbcTemplate jdbc, MonitoringProbe probe,
            @Value("${opspilot.monitoring.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.probe = probe;
        this.enabled = enabled;
    }

    @Scheduled(initialDelay = 30_000, fixedDelay = 300_000)
    void runChecks() {
        if (!enabled) return;
        jdbc.update("DELETE FROM monitoring_samples WHERE checked_at < CURRENT_TIMESTAMP - INTERVAL '7 days'");
        for (MonitoringTarget target : MonitoringTarget.values()) {
            if (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM monitored_services WHERE endpoint = ? AND enabled)",
                    Boolean.class, target.endpoint()))) continue;
            try {
                var result = probe.check(target);
                jdbc.update("INSERT INTO monitoring_samples (target_key, healthy, http_status, latency_ms) VALUES (?, ?, ?, ?)",
                        target.name(), result.healthy(), result.httpStatus(), result.latencyMs());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
