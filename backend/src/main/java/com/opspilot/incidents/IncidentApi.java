package com.opspilot.incidents;

import com.opspilot.operations.OperationalEvents;
import com.opspilot.operations.OperationalEvents.Type;

import com.opspilot.identity.WorkspaceAccess;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/incidents")
public class IncidentApi {
    private static final String WORKSPACE = "X-Workspace-Id";
    private final JdbcTemplate jdbc;

    private final WorkspaceAccess access;
    private final OperationalEvents events;

    public IncidentApi(JdbcTemplate jdbc, WorkspaceAccess access, OperationalEvents events) { this.jdbc = jdbc; this.access = access; this.events = events; }

    public enum Severity { LOW, MEDIUM, HIGH, CRITICAL }
    public enum Action { ACKNOWLEDGE, RESOLVE }
    public record Incident(UUID id, String serviceName, String severity, String status, Instant openedAt, Instant resolvedAt) {}
    public record Alert(long id, UUID incidentId, String serviceName, String kind, Instant createdAt, boolean read) {}
    public record Rule(UUID serviceId, String name, int threshold, String severity, boolean enabled) {}
    public record Report(long activeIncidents, long unreadAlerts, List<Incident> incidents, List<Alert> alerts, List<Rule> rules) {}
    public record Change(@NotNull UUID incidentId, @NotNull Action action) {}
    public record ReadAlert(@NotNull Long alertId) {}
    public record RuleInput(@NotNull UUID serviceId, @Min(1) @Max(10) int threshold, @NotNull Severity severity, @NotNull Boolean enabled) {}

    private void authorize(UUID workspace, Principal principal, boolean write) {
        access.require(workspace, principal, write);
    }

    @GetMapping("/summary")
    @Transactional(readOnly = true)
    public Report summary(@RequestHeader(WORKSPACE) UUID workspace, Principal principal) {
        authorize(workspace, principal, false);
        var incidents = jdbc.query("""
                SELECT * FROM incidents WHERE workspace_id = ? ORDER BY opened_at DESC, id LIMIT 100
                """, (row, n) -> {
                    var resolved = row.getTimestamp("resolved_at");
                    return new Incident(row.getObject("id", UUID.class), row.getString("service_name"), row.getString("severity"),
                            row.getString("status"), row.getTimestamp("opened_at").toInstant(), resolved == null ? null : resolved.toInstant());
                }, workspace);
        var alerts = jdbc.query("""
                SELECT a.*, i.service_name FROM incident_alerts a JOIN incidents i ON i.id = a.incident_id
                WHERE i.workspace_id = ? ORDER BY a.created_at DESC, a.id DESC LIMIT 100
                """, (row, n) -> new Alert(row.getLong("id"), row.getObject("incident_id", UUID.class), row.getString("service_name"),
                row.getString("kind"), row.getTimestamp("created_at").toInstant(), row.getTimestamp("read_at") != null), workspace);
        var rules = jdbc.query("""
                SELECT s.id, s.name, COALESCE(r.failure_threshold,2) AS threshold,
                    COALESCE(r.severity,'HIGH') AS severity, COALESCE(r.enabled,TRUE) AS enabled
                FROM monitored_services s LEFT JOIN incident_rules r ON r.service_id = s.id
                WHERE s.workspace_id = ? ORDER BY s.name, s.id
                """, (row, n) -> new Rule(row.getObject("id", UUID.class), row.getString("name"), row.getInt("threshold"),
                row.getString("severity"), row.getBoolean("enabled")), workspace);
        long active = jdbc.queryForObject("SELECT COUNT(*) FROM incidents WHERE workspace_id = ? AND status <> 'RESOLVED'", Long.class, workspace);
        long unread = jdbc.queryForObject("SELECT COUNT(*) FROM incident_alerts a JOIN incidents i ON i.id = a.incident_id WHERE i.workspace_id = ? AND a.read_at IS NULL", Long.class, workspace);
        return new Report(active, unread, incidents, alerts, rules);
    }

    @PostMapping("/transition")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void transition(@RequestHeader(WORKSPACE) UUID workspace, Principal principal, @Valid @RequestBody Change change) {
        authorize(workspace, principal, true);
        int updated;
        if (change.action() == Action.ACKNOWLEDGE) {
            updated = jdbc.update("UPDATE incidents SET status = 'ACKNOWLEDGED' WHERE id = ? AND workspace_id = ? AND status = 'OPEN'", change.incidentId(), workspace);
        } else {
            updated = jdbc.update("UPDATE incidents SET status = 'RESOLVED', resolved_at = CURRENT_TIMESTAMP WHERE id = ? AND workspace_id = ? AND status <> 'RESOLVED'", change.incidentId(), workspace);
        }
        if (updated == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        jdbc.update("INSERT INTO incident_alerts(incident_id, kind) VALUES (?, ?)", change.incidentId(),
                change.action() == Action.ACKNOWLEDGE ? "ACKNOWLEDGED" : "RESOLVED");
        var incident = jdbc.queryForObject("SELECT service_id, service_name FROM incidents WHERE id = ? AND workspace_id = ?",
                (row, n) -> new Changed(row.getObject("service_id", UUID.class), row.getString("service_name")), change.incidentId(), workspace);
        if (incident != null) events.record(workspace, incident.service(), principal,
                change.action() == Action.ACKNOWLEDGE ? Type.INCIDENT_ACKNOWLEDGED : Type.INCIDENT_RESOLVED,
                incident.name(), "Manual incident transition");
    }

    private record Changed(UUID service, String name) {}

    @PostMapping("/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void read(@RequestHeader(WORKSPACE) UUID workspace, Principal principal, @Valid @RequestBody ReadAlert input) {
        authorize(workspace, principal, true);
        int updated = jdbc.update("""
                UPDATE incident_alerts a SET read_at = COALESCE(a.read_at, CURRENT_TIMESTAMP)
                FROM incidents i WHERE a.incident_id = i.id AND i.workspace_id = ? AND a.id = ?
                """, workspace, input.alertId());
        if (updated == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    @PutMapping("/rule")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void rule(@RequestHeader(WORKSPACE) UUID workspace, Principal principal, @Valid @RequestBody RuleInput input) {
        authorize(workspace, principal, true);
        int updated = jdbc.update("""
                INSERT INTO incident_rules(service_id, failure_threshold, severity, enabled)
                SELECT id, ?, ?, ? FROM monitored_services WHERE id = ? AND workspace_id = ?
                ON CONFLICT(service_id) DO UPDATE SET failure_threshold = EXCLUDED.failure_threshold,
                    severity = EXCLUDED.severity, enabled = EXCLUDED.enabled, failure_streak = 0
                """, input.threshold(), input.severity().name(), input.enabled(), input.serviceId(), workspace);
        if (updated == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        String name = jdbc.queryForObject("SELECT name FROM monitored_services WHERE id = ? AND workspace_id = ?", String.class, input.serviceId(), workspace);
        events.record(workspace, input.serviceId(), principal, Type.ALERT_RULE_UPDATED, name,
                input.threshold() + " failures · " + input.severity() + " · " + (input.enabled() ? "enabled" : "disabled"));
    }
}
