package com.opspilot.operations;

import com.opspilot.identity.WorkspaceAccess;
import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/operations")
public class OperationsApi {
    private final JdbcTemplate jdbc;
    private final WorkspaceAccess access;

    public OperationsApi(JdbcTemplate jdbc, WorkspaceAccess access) { this.jdbc = jdbc; this.access = access; }

    public record Event(long id, UUID serviceId, String origin, String type, String subject, String detail,
                        String actorName, Instant createdAt) {}
    public record Correlation(UUID incidentId, String serviceName, String incidentStatus, Instant openedAt,
                              UUID deploymentId, String deploymentTitle, String deploymentStatus, String source,
                              Instant deployedAt, long lagSeconds) {}
    public record Report(List<Event> events, List<Correlation> correlations) {}

    @GetMapping("/summary")
    @Transactional(readOnly = true)
    public Report summary(@RequestHeader("X-Workspace-Id") UUID workspace, Principal principal) {
        access.require(workspace, principal, false);
        var events = jdbc.query("""
                SELECT e.id, e.service_id, e.origin, e.event_type, e.subject, e.detail, u.username, e.created_at
                FROM operational_events e LEFT JOIN users u ON u.id = e.actor_id
                WHERE e.workspace_id = ? ORDER BY e.created_at DESC, e.id DESC LIMIT 100
                """, (row, n) -> new Event(row.getLong("id"), row.getObject("service_id", UUID.class), row.getString("origin"),
                row.getString("event_type"), row.getString("subject"), row.getString("detail"), row.getString("username"),
                row.getTimestamp("created_at").toInstant()), workspace);
        var correlations = jdbc.query("""
                SELECT i.id AS incident_id, i.service_name, i.status AS incident_status, i.opened_at,
                    d.id AS deployment_id, d.title, d.status AS deployment_status, d.source, d.occurred_at
                FROM incidents i JOIN LATERAL (
                    SELECT id, title, status, source, occurred_at FROM deployment_records
                    WHERE workspace_id = i.workspace_id AND service_id = i.service_id AND kind = 'DEPLOYMENT'
                        AND status IN ('SUCCESS', 'FAILURE', 'ERROR')
                        AND occurred_at <= i.opened_at AND occurred_at >= i.opened_at - INTERVAL '24 hours'
                    ORDER BY occurred_at DESC, id LIMIT 1
                ) d ON TRUE WHERE i.workspace_id = ? ORDER BY i.opened_at DESC, i.id LIMIT 20
                """, (row, n) -> {
                    Instant opened = row.getTimestamp("opened_at").toInstant();
                    Instant deployed = row.getTimestamp("occurred_at").toInstant();
                    return new Correlation(row.getObject("incident_id", UUID.class), row.getString("service_name"),
                            row.getString("incident_status"), opened, row.getObject("deployment_id", UUID.class),
                            row.getString("title"), row.getString("deployment_status"), row.getString("source"),
                            deployed, Duration.between(deployed, opened).getSeconds());
                }, workspace);
        return new Report(events, correlations);
    }
}
