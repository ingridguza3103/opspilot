package com.opspilot.monitoring;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToDoubleFunction;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Cached global operator metrics. No tenant identifiers or untrusted URLs become labels. */
@Component
@ConditionalOnProperty(name = "opspilot.metrics.enabled", havingValue = "true")
class MonitoringMetrics {
    private static final Window EMPTY = new Window(0, 0, 0, 0, 0, Double.NaN, Double.NaN);
    private record Window(long checks, long successes, long attempts, long manual, long recovered,
                          double meanLatencySeconds, double meanRecoverySeconds) {}
    private record Snapshot(Map<String, Window> targets, long incidents, long alerts, long cycles, long refreshedAt) {}
    private final AtomicReference<Snapshot> snapshot = new AtomicReference<>(new Snapshot(Map.of(), 0, 0, 0, 0));
    private final JdbcTemplate jdbc;

    MonitoringMetrics(JdbcTemplate jdbc, MeterRegistry registry) {
        this.jdbc = jdbc;
        for (MonitoringTarget target : MonitoringTarget.values()) {
            register(registry, target, "checks", Window::checks);
            register(registry, target, "successes", Window::successes);
            register(registry, target, "attempts", Window::attempts);
            register(registry, target, "manual", Window::manual);
            register(registry, target, "recovered", Window::recovered);
            register(registry, target, "mean_latency_seconds", Window::meanLatencySeconds);
            register(registry, target, "mean_recovery_seconds", Window::meanRecoverySeconds);
        }
        Gauge.builder("opspilot.incidents.active", snapshot, ref -> ref.get().incidents()).register(registry);
        Gauge.builder("opspilot.alerts.unread", snapshot, ref -> ref.get().alerts()).register(registry);
        Gauge.builder("opspilot.monitoring.cycles.active", snapshot, ref -> ref.get().cycles()).register(registry);
        Gauge.builder("opspilot.metrics.snapshot.timestamp.seconds", snapshot, ref -> ref.get().refreshedAt()).register(registry);
    }

    private void register(MeterRegistry registry, MonitoringTarget target, String metric, ToDoubleFunction<Window> value) {
        Gauge.builder("opspilot.monitoring.window." + metric, snapshot,
                ref -> value.applyAsDouble(ref.get().targets().getOrDefault(target.name(), EMPTY)))
                .tag("target", target.name()).description("Rolling 24-hour adaptive monitoring window").register(registry);
    }

    @Scheduled(initialDelay = 10_000, fixedDelay = 60_000)
    void refresh() {
        var targets = jdbc.query("""
                SELECT target_key, COUNT(*) AS checks, COUNT(*) FILTER (WHERE healthy) AS successes,
                    SUM(attempts) AS attempts, COUNT(*) FILTER (WHERE manual) AS manual,
                    COUNT(*) FILTER (WHERE recovery_ms IS NOT NULL) AS recovered,
                    AVG(latency_ms) FILTER (WHERE healthy AND attempts = 1) / 1000.0 AS mean_latency,
                    AVG(recovery_ms) / 1000.0 AS mean_recovery
                FROM monitoring_samples WHERE adaptive AND checked_at >= CURRENT_TIMESTAMP - INTERVAL '24 hours'
                GROUP BY target_key
                """, (org.springframework.jdbc.core.ResultSetExtractor<Map<String, Window>>) rows -> {
                    Map<String, Window> windows = new java.util.HashMap<>();
                    while (rows.next()) {
                        BigDecimal latency = rows.getBigDecimal("mean_latency");
                        BigDecimal recovery = rows.getBigDecimal("mean_recovery");
                        windows.put(rows.getString("target_key"), new Window(rows.getLong("checks"), rows.getLong("successes"),
                                rows.getLong("attempts"), rows.getLong("manual"), rows.getLong("recovered"),
                                latency == null ? Double.NaN : latency.doubleValue(),
                                recovery == null ? Double.NaN : recovery.doubleValue()));
                    }
                    return Map.copyOf(windows);
                });
        long incidents = jdbc.queryForObject("SELECT COUNT(*) FROM incidents WHERE status <> 'RESOLVED'", Long.class);
        long alerts = jdbc.queryForObject("SELECT COUNT(*) FROM incident_alerts WHERE read_at IS NULL", Long.class);
        long cycles = jdbc.queryForObject("SELECT COUNT(*) FROM monitoring_cycles WHERE active", Long.class);
        snapshot.set(new Snapshot(targets, incidents, alerts, cycles, Instant.now().getEpochSecond()));
    }
}
