package com.opspilot.monitoring;

import com.opspilot.registry.ServiceRegistry;
import java.security.Principal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/monitoring")
public class MonitoringApi {
    private final ServiceRegistry registry;
    private final JdbcTemplate jdbc;
    private final boolean enabled;

    public MonitoringApi(ServiceRegistry registry, JdbcTemplate jdbc,
            @Value("${opspilot.monitoring.enabled:false}") boolean enabled) {
        this.registry = registry;
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    public record Summary(UUID serviceId, String name, String state, long checks, long successful,
            Double averageLatencyMs, Instant lastChecked) {}
    public record Report(boolean schedulerEnabled, List<Summary> services) {}
    private record Stats(long checks, long successful, Double averageLatencyMs, Instant lastChecked, Boolean latestHealthy) {}

    @GetMapping("/summary")
    public Report summary(@RequestHeader("X-Workspace-Id") UUID workspaceId, Principal principal) {
        // Reuse the registry's server-side membership checks before accessing monitoring data.
        var services = registry.list(workspaceId, principal);
        Map<MonitoringTarget, Stats> cache = new EnumMap<>(MonitoringTarget.class);
        Instant staleBefore = Instant.now().minus(15, ChronoUnit.MINUTES);
        return new Report(enabled, services.stream().map(service -> summarize(service, cache, staleBefore)).toList());
    }

    private Summary summarize(ServiceRegistry.ServiceResponse service, Map<MonitoringTarget, Stats> cache, Instant staleBefore) {
        var target = MonitoringTarget.matching(service.endpoint());
        if (!service.enabled()) return empty(service, "DISABLED");
        if (target.isEmpty()) return empty(service, "UNSUPPORTED");
        Stats stats = cache.computeIfAbsent(target.orElseThrow(), this::stats);
        String state;
        if (!enabled) state = "PAUSED";
        else if (stats.lastChecked() == null) state = "PENDING";
        else if (stats.lastChecked().isBefore(staleBefore)) state = "STALE";
        else state = Boolean.TRUE.equals(stats.latestHealthy()) ? "UP" : "DOWN";
        return new Summary(service.id(), service.name(), state, stats.checks(), stats.successful(), stats.averageLatencyMs(), stats.lastChecked());
    }

    private static Summary empty(ServiceRegistry.ServiceResponse service, String state) {
        return new Summary(service.id(), service.name(), state, 0, 0, null, null);
    }

    private Stats stats(MonitoringTarget target) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS checks, COUNT(*) FILTER (WHERE healthy) AS successful,
                    CAST(AVG(latency_ms) FILTER (WHERE http_status IS NOT NULL) AS DOUBLE PRECISION) AS average_latency,
                    MAX(checked_at) AS last_checked,
                    (ARRAY_AGG(healthy ORDER BY checked_at DESC, id DESC))[1] AS latest_healthy
                FROM monitoring_samples
                WHERE target_key = ? AND checked_at >= CURRENT_TIMESTAMP - INTERVAL '24 hours'
                """, (row, number) -> {
                    var last = row.getTimestamp("last_checked");
                    return new Stats(row.getLong("checks"), row.getLong("successful"),
                            row.getObject("average_latency", Double.class), last == null ? null : last.toInstant(),
                            row.getObject("latest_healthy", Boolean.class));
                }, target.name());
    }
}
