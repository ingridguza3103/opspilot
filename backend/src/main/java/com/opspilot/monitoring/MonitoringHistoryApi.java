package com.opspilot.monitoring;

import com.opspilot.registry.ServiceRegistry;
import java.security.Principal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/monitoring")
public class MonitoringHistoryApi {
    private final ServiceRegistry registry;
    private final JdbcTemplate jdbc;

    public MonitoringHistoryApi(ServiceRegistry registry, JdbcTemplate jdbc) { this.registry = registry; this.jdbc = jdbc; }

    public record Bucket(Instant hour, long checks, long successful, Double averageLatencyMs) {}
    public record History(List<Bucket> buckets) {}
    private record Totals(long checks, long successful, long latencySum, long latencyCount) {
        Totals plus(Totals other) {
            return new Totals(checks + other.checks, successful + other.successful, latencySum + other.latencySum, latencyCount + other.latencyCount);
        }
    }

    @GetMapping("/history")
    @Transactional(readOnly = true)
    public History history(@RequestHeader("X-Workspace-Id") UUID workspace, Principal principal) {
        var targets = EnumSet.noneOf(MonitoringTarget.class);
        for (var service : registry.list(workspace, principal)) {
            if (service.enabled()) MonitoringTarget.matching(service.endpoint()).ifPresent(targets::add);
        }
        Instant end = Instant.now().truncatedTo(ChronoUnit.HOURS);
        Instant start = end.minus(23, ChronoUnit.HOURS);
        Map<Instant, Totals> hours = new TreeMap<>();
        for (int hour = 0; hour < 24; hour++) hours.put(start.plus(hour, ChronoUnit.HOURS), new Totals(0, 0, 0, 0));
        for (var target : targets) {
            jdbc.query("""
                    SELECT date_trunc('hour', checked_at, 'UTC') AS bucket, COUNT(*) AS checks,
                        COUNT(*) FILTER (WHERE healthy) AS successful,
                        COALESCE(SUM(latency_ms) FILTER (WHERE healthy AND attempts = 1), 0) AS latency_sum,
                        COUNT(*) FILTER (WHERE healthy AND attempts = 1) AS latency_count
                    FROM monitoring_samples WHERE target_key = ? AND adaptive AND NOT manual
                        AND checked_at >= ? AND checked_at <= clock_timestamp()
                    GROUP BY bucket
                    """, (org.springframework.jdbc.core.RowCallbackHandler) row -> {
                        Instant hour = row.getTimestamp("bucket").toInstant();
                        Totals total = new Totals(row.getLong("checks"), row.getLong("successful"), row.getLong("latency_sum"), row.getLong("latency_count"));
                        if (hours.containsKey(hour)) hours.merge(hour, total, Totals::plus);
                    }, target.name(), Timestamp.from(start));
        }
        return new History(hours.entrySet().stream().map(entry -> {
            Totals total = entry.getValue();
            return new Bucket(entry.getKey(), total.checks(), total.successful(),
                    total.latencyCount() == 0 ? null : (double) total.latencySum() / total.latencyCount());
        }).toList());
    }
}
