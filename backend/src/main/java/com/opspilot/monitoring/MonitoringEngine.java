package com.opspilot.monitoring;

import java.time.Instant;
import java.time.Duration;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Component
class MonitoringEngine {
    private final JdbcTemplate jdbc;
    private final MonitoringProbe probe;
    private final boolean enabled;
    private final TransactionTemplate transaction;
    private final Executor executor;
    private final Set<MonitoringTarget> inFlight = ConcurrentHashMap.newKeySet();

    MonitoringEngine(JdbcTemplate jdbc, MonitoringProbe probe,
            @Value("${opspilot.monitoring.enabled:false}") boolean enabled,
            PlatformTransactionManager manager, @Qualifier("monitoringExecutor") Executor executor) {
        this.jdbc = jdbc;
        this.probe = probe;
        this.enabled = enabled;
        this.transaction = new TransactionTemplate(manager);
        this.executor = executor;
    }

    private record Cycle(Instant started, Instant deadline, int attempts, Integer lastStatus, Long lastLatency) {}

    @Scheduled(initialDelay = 30_000, fixedDelay = 5_000)
    void runChecks() {
        if (!enabled) return;
        for (MonitoringTarget target : MonitoringTarget.values()) {
            if (!Boolean.TRUE.equals(jdbc.queryForObject(
                    """
                    SELECT EXISTS (SELECT 1 FROM monitored_services WHERE endpoint = ? AND enabled)
                    AND NOT EXISTS (SELECT 1 FROM monitoring_cycles WHERE target_key = ?
                        AND (next_attempt > clock_timestamp() OR lease_until > clock_timestamp()))
                    """, Boolean.class, target.endpoint(), target.name()))) continue;
            if (inFlight.add(target)) {
                try {
                    executor.execute(() -> runTarget(target));
                } catch (RejectedExecutionException exception) {
                    inFlight.remove(target);
                }
            }
        }
    }

    @Scheduled(initialDelay = 30_000, fixedDelay = 3_600_000)
    void pruneSamples() {
        if (enabled) jdbc.update("DELETE FROM monitoring_samples WHERE checked_at < CURRENT_TIMESTAMP - INTERVAL '7 days'");
    }

    private void runTarget(MonitoringTarget target) {
        try {
            attempt(target);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } finally {
            inFlight.remove(target);
        }
    }

    private void attempt(MonitoringTarget target) throws InterruptedException {
        String key = target.name();
        UUID token = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO monitoring_cycles(target_key, started_at, deadline, next_attempt)
                VALUES (?, clock_timestamp(), clock_timestamp() + INTERVAL '120 seconds', clock_timestamp())
                ON CONFLICT DO NOTHING
                """, key);
        var claims = jdbc.query("""
                UPDATE monitoring_cycles SET lease_until = clock_timestamp() + INTERVAL '30 seconds', lease_token = ?,
                    started_at = CASE WHEN active THEN started_at ELSE clock_timestamp() END,
                    deadline = CASE WHEN active THEN deadline ELSE clock_timestamp() + INTERVAL '120 seconds' END,
                    attempts = CASE WHEN active THEN attempts ELSE 0 END,
                    last_status = CASE WHEN active THEN last_status ELSE NULL END,
                    last_latency_ms = CASE WHEN active THEN last_latency_ms ELSE NULL END, active = TRUE
                WHERE target_key = ? AND next_attempt <= clock_timestamp() AND lease_until <= clock_timestamp()
                    AND EXISTS (SELECT 1 FROM monitored_services WHERE endpoint = ? AND enabled)
                RETURNING started_at, deadline, attempts, last_status, last_latency_ms
                """, (row, n) -> new Cycle(row.getTimestamp(1).toInstant(), row.getTimestamp(2).toInstant(), row.getInt(3),
                        row.getObject(4, Integer.class), row.getObject(5, Long.class)), token, key, target.endpoint());
        if (claims.isEmpty()) return;
        Cycle cycle = claims.getFirst();
        Duration remaining = Duration.between(Instant.now(), cycle.deadline());
        boolean expired = cycle.attempts() > 0 && (remaining.isNegative() || remaining.isZero());
        MonitoringProbe.Result result;
        if (expired) {
            result = new MonitoringProbe.Result(false, cycle.lastStatus(), cycle.lastLatency() == null ? 0 : cycle.lastLatency());
        } else {
            result = probe.check(target, attemptTimeout(remaining));
        }
        Instant finished = Instant.now();
        int attempts = cycle.attempts() + (expired ? 0 : 1);
        boolean complete = expired || result.healthy() || !finished.isBefore(cycle.deadline());
        transaction.executeWithoutResult(status -> {
            int updated = jdbc.update("""
                    UPDATE monitoring_cycles SET attempts = ?, active = ?, last_status = ?, last_latency_ms = ?,
                        lease_until = '-infinity', lease_token = NULL,
                        next_attempt = CASE WHEN ? THEN started_at + INTERVAL '60 minutes'
                            ELSE LEAST(deadline, clock_timestamp() + INTERVAL '15 seconds') END
                    WHERE target_key = ? AND lease_token = ?
                    """, attempts, !complete, result.httpStatus(), result.latencyMs(), complete, key, token);
            if (updated == 1 && complete) {
                Long recovery = result.healthy() && attempts > 1
                        ? Math.max(0, Duration.between(cycle.started(), finished).toMillis()) : null;
                jdbc.update("""
                        INSERT INTO monitoring_samples(target_key, healthy, http_status, latency_ms, attempts, recovery_ms, adaptive)
                        VALUES (?, ?, ?, ?, ?, ?, TRUE)
                        """, key, result.healthy(), result.httpStatus(), result.latencyMs(), attempts, recovery);
            }
        });
    }
    private static Duration attemptTimeout(Duration remaining) {
        if (remaining.isNegative() || remaining.isZero()) return Duration.ofMillis(1);
        Duration maximum = Duration.ofSeconds(10);
        return remaining.compareTo(maximum) > 0 ? maximum : remaining;
    }
}
