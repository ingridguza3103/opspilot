package com.opspilot.intelligence;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToDoubleFunction;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Operator-only cached database gauges. No tenant identifiers, prompts or model output are exported. */
@Component
@ConditionalOnProperty(name = "opspilot.metrics.enabled", havingValue = "true")
class IntelligenceMetrics {
    private record Snapshot(long attempts, long succeeded, long failed, long running, double charged,
                            double reported, long inputTokens, long outputTokens, double meanLatency,
                            long reports, long eligible, long withoutAttempt, long refreshedAt) {}
    private final AtomicReference<Snapshot> snapshot = new AtomicReference<>(
            new Snapshot(0, 0, 0, 0, 0, 0, 0, 0, Double.NaN, 0, 0, 0, 0));
    private final JdbcTemplate jdbc;

    IntelligenceMetrics(JdbcTemplate jdbc, MeterRegistry registry) {
        this.jdbc = jdbc;
        register(registry, "ai.day.attempts", Snapshot::attempts);
        register(registry, "ai.day.succeeded", Snapshot::succeeded);
        register(registry, "ai.day.failed", Snapshot::failed);
        register(registry, "ai.day.running", Snapshot::running);
        register(registry, "ai.day.charged.neurons", Snapshot::charged);
        register(registry, "ai.day.reported.neurons", Snapshot::reported);
        register(registry, "ai.day.input.tokens", Snapshot::inputTokens);
        register(registry, "ai.day.output.tokens", Snapshot::outputTokens);
        register(registry, "ai.day.mean.latency.seconds", Snapshot::meanLatency);
        register(registry, "intelligence.window.reports", Snapshot::reports);
        register(registry, "intelligence.window.eligible", Snapshot::eligible);
        register(registry, "intelligence.window.without.attempt", Snapshot::withoutAttempt);
        register(registry, "intelligence.snapshot.timestamp.seconds", Snapshot::refreshedAt);
    }

    private void register(MeterRegistry registry, String name, ToDoubleFunction<Snapshot> value) {
        Gauge.builder("opspilot." + name, snapshot, ref -> value.applyAsDouble(ref.get())).register(registry);
    }

    @Scheduled(initialDelay = 15_000, fixedDelay = 60_000, scheduler = "taskScheduler")
    void refresh() {
        // One database statement gives a consistent snapshot; no query on the scrape path.
        var next = jdbc.queryForObject("""
                WITH daily AS (
                    SELECT COUNT(*) AS attempts, COUNT(*) FILTER (WHERE status = 'SUCCEEDED') AS succeeded,
                        COUNT(*) FILTER (WHERE status = 'FAILED') AS failed,
                        COUNT(*) FILTER (WHERE status = 'RUNNING') AS running,
                        COALESCE(SUM(charged_neurons), 0) AS charged,
                        COALESCE(SUM(reported_neurons), 0) AS reported,
                        COALESCE(SUM(input_tokens), 0) AS input_tokens,
                        COALESCE(SUM(output_tokens), 0) AS output_tokens,
                        AVG(latency_ms) / 1000.0 AS mean_latency
                    FROM ai_usage WHERE usage_day = (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')::date
                ), reports AS (
                    SELECT COUNT(*) AS reports,
                        COUNT(*) FILTER (WHERE i.report->>'enrichmentReason' <> 'NOT_ELIGIBLE') AS eligible,
                        COUNT(*) FILTER (WHERE e.id IS NULL) AS without_attempt
                    FROM operational_insights i LEFT JOIN ai_enrichments e ON e.insight_id = i.id
                    WHERE i.created_at >= CURRENT_TIMESTAMP - INTERVAL '24 hours'
                ) SELECT * FROM daily CROSS JOIN reports
                """, (row, n) -> {
            var latency = row.getBigDecimal("mean_latency");
            return new Snapshot(row.getLong("attempts"), row.getLong("succeeded"), row.getLong("failed"),
                    row.getLong("running"), row.getDouble("charged"), row.getDouble("reported"),
                    row.getLong("input_tokens"), row.getLong("output_tokens"),
                    latency == null ? Double.NaN : latency.doubleValue(), row.getLong("reports"),
                    row.getLong("eligible"), row.getLong("without_attempt"), Instant.now().getEpochSecond());
        });
        snapshot.set(Objects.requireNonNull(next));
    }
}
