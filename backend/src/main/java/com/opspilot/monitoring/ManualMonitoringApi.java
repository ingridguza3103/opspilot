package com.opspilot.monitoring;

import com.opspilot.operations.OperationalEvents;
import com.opspilot.operations.OperationalEvents.Type;

import com.opspilot.identity.WorkspaceAccess;
import com.opspilot.registry.ServiceRegistry;
import java.security.Principal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/monitoring")
public class ManualMonitoringApi {
    private final JdbcTemplate jdbc;
    private final WorkspaceAccess access;
    private final ServiceRegistry registry;
    private final boolean enabled;
    private final OperationalEvents events;

    public ManualMonitoringApi(JdbcTemplate jdbc, WorkspaceAccess access, ServiceRegistry registry,
            @Value("${opspilot.monitoring.enabled:false}") boolean enabled, OperationalEvents events) {
        this.jdbc = jdbc;
        this.access = access;
        this.registry = registry;
        this.enabled = enabled;
        this.events = events;
    }

    public record Request(UUID serviceId) {}
    public record Result(int queued, int unavailable) {}

    @PostMapping("/run")
    @Transactional
    public Result run(@RequestHeader("X-Workspace-Id") UUID workspace, Principal principal, @RequestBody Request request) {
        access.require(workspace, principal, true);
        if (!enabled) throw new ResponseStatusException(HttpStatus.CONFLICT, "Monitoring disabled");
        List<ServiceRegistry.ServiceResponse> services = registry.list(workspace, principal);
        if (request.serviceId() != null) {
            services = services.stream().filter(service -> service.id().equals(request.serviceId())).toList();
            if (services.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var targets = new LinkedHashSet<MonitoringTarget>();
        for (var service : services) {
            if (service.enabled()) MonitoringTarget.matching(service.endpoint()).ifPresent(targets::add);
        }
        int queued = 0;
        // Stable ordering prevents deadlocks for simultaneous bulk requests.
        for (var target : targets.stream().sorted().toList()) queued += enqueue(target);
        if (queued > 0) events.record(workspace, request.serviceId(), principal, Type.MONITORING_REQUESTED,
                "Manual monitoring", queued + " target(s) queued");
        return new Result(queued, targets.size() - queued);
    }

    private int enqueue(MonitoringTarget target) {
        // If a target has never run, let the scheduled engine take its first sample.
        // Only inactive, future-due rows may be manually advanced. Preserve the scheduled due time.
        return jdbc.update("""
                UPDATE monitoring_cycles SET manual = TRUE, active = TRUE, scheduled_next = next_attempt,
                    started_at = clock_timestamp(), deadline = clock_timestamp() + INTERVAL '120 seconds',
                    next_attempt = clock_timestamp(), attempts = 0, last_status = NULL, last_latency_ms = NULL, last_failure_reason = NULL,
                    last_manual_at = clock_timestamp(),
                    manual_count = CASE WHEN manual_window_start IS NULL OR manual_window_start <= clock_timestamp() - INTERVAL '24 hours'
                        THEN 1 ELSE manual_count + 1 END,
                    manual_window_start = CASE WHEN manual_window_start IS NULL OR manual_window_start <= clock_timestamp() - INTERVAL '24 hours'
                        THEN clock_timestamp() ELSE manual_window_start END
                WHERE target_key = ? AND NOT active AND next_attempt > clock_timestamp()
                    AND lease_until <= clock_timestamp()
                    AND (last_manual_at IS NULL OR last_manual_at <= clock_timestamp() - INTERVAL '5 minutes')
                    AND (manual_window_start IS NULL OR manual_window_start <= clock_timestamp() - INTERVAL '24 hours' OR manual_count < 2)
                    AND EXISTS (SELECT 1 FROM monitored_services WHERE endpoint = ? AND enabled)
                """, target.name(), target.endpoint());
    }
}
