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
            Double averageLatencyMs, Instant lastChecked, long recovered, Double averageRecoveryMs, long manualChecks, String lastFailure) {}
    public record Report(boolean schedulerEnabled, List<Summary> services) {}
    private record Stats(long checks, long successful, Double averageLatencyMs, Instant lastChecked, Boolean latestHealthy, long recovered, Double averageRecoveryMs, Boolean latestRecovered, boolean recovering, boolean checking, long manualChecks, String lastFailure) {}

    @GetMapping("/summary")
    public Report summary(@RequestHeader("X-Workspace-Id") UUID workspaceId, Principal principal) {
        // Reuse the registry's server-side membership checks before accessing monitoring data.
        var services = registry.list(workspaceId, principal);
        Map<MonitoringTarget, Stats> cache = new EnumMap<>(MonitoringTarget.class);
        Instant staleBefore = Instant.now().minus(90, ChronoUnit.MINUTES);
        return new Report(enabled, services.stream().map(service -> summarize(service, cache, staleBefore)).toList());
    }

    private Summary summarize(ServiceRegistry.ServiceResponse service, Map<MonitoringTarget, Stats> cache, Instant staleBefore) {
        var target = MonitoringTarget.matching(service.endpoint());
        if (!service.enabled()) return empty(service, "DISABLED");
        if (target.isEmpty()) return empty(service, "UNSUPPORTED");
        Stats stats = cache.computeIfAbsent(target.orElseThrow(), this::stats);
        String state;
        if (!enabled) state = "PAUSED";
        else if (stats.checking()) state = "CHECKING";
        else if (stats.recovering()) state = "RECOVERING";
        else if (stats.lastChecked() == null) state = "PENDING";
        else if (stats.lastChecked().isBefore(staleBefore)) state = "STALE";
        else if (!Boolean.TRUE.equals(stats.latestHealthy())) state = "DOWN";
        else state = Boolean.TRUE.equals(stats.latestRecovered()) ? "RECOVERED" : "UP";
        return new Summary(service.id(), service.name(), state, stats.checks(), stats.successful(), stats.averageLatencyMs(), stats.lastChecked(), stats.recovered(), stats.averageRecoveryMs(), stats.manualChecks(), stats.lastFailure());
    }

    private static Summary empty(ServiceRegistry.ServiceResponse service, String state) {
        return new Summary(service.id(), service.name(), state, 0, 0, null, null, 0, null, 0, null);
    }

    private Stats stats(MonitoringTarget target) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS checks, COUNT(*) FILTER (WHERE healthy) AS successful,
                    EXISTS (SELECT 1 FROM monitoring_cycles WHERE target_key = ? AND active AND attempts > 0) AS recovering,
                    EXISTS (SELECT 1 FROM monitoring_cycles WHERE target_key = ? AND active AND attempts = 0) AS checking,
                    COUNT(*) FILTER (WHERE manual) AS manual_checks,
                    CAST(AVG(latency_ms) FILTER (WHERE healthy AND attempts = 1) AS DOUBLE PRECISION) AS average_latency,
                    MAX(checked_at) AS last_checked,
                    COUNT(*) FILTER (WHERE recovery_ms IS NOT NULL) AS recovered,
                    CAST(AVG(recovery_ms) AS DOUBLE PRECISION) AS average_recovery,
                    (ARRAY_AGG(recovery_ms IS NOT NULL ORDER BY checked_at DESC, id DESC))[1] AS latest_recovered,
                    (ARRAY_AGG(healthy ORDER BY checked_at DESC, id DESC))[1] AS latest_healthy,
                    (ARRAY_AGG(failure_reason ORDER BY checked_at DESC, id DESC))[1] AS latest_failure
                FROM monitoring_samples
                WHERE target_key = ? AND adaptive AND checked_at >= CURRENT_TIMESTAMP - INTERVAL '24 hours'
                """, (row, number) -> {
                    var last = row.getTimestamp("last_checked");
                    return new Stats(row.getLong("checks"), row.getLong("successful"),
                            row.getObject("average_latency", Double.class), last == null ? null : last.toInstant(),
                            row.getObject("latest_healthy", Boolean.class), row.getLong("recovered"),
                            row.getObject("average_recovery", Double.class), row.getObject("latest_recovered", Boolean.class), row.getBoolean("recovering"), row.getBoolean("checking"), row.getLong("manual_checks"), row.getString("latest_failure"));
                }, target.name(), target.name(), target.name());
    }
}
