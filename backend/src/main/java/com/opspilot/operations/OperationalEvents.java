package com.opspilot.operations;

import java.security.Principal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Internal audit writer. Callers authorize workspace access and write events in their business transaction. */
@Component
public class OperationalEvents {
    public enum Type {
        SERVICE_CREATED, SERVICE_UPDATED, SERVICE_DELETED, MONITORING_REQUESTED,
        INCIDENT_OPENED, INCIDENT_ACKNOWLEDGED, INCIDENT_RESOLVED, ALERT_RULE_UPDATED,
        INTEGRATION_CONFIGURED, INTEGRATION_REVOKED, DEPLOYMENT_RECORDED, GITHUB_WORKFLOW, GITHUB_DEPLOYMENT
    }

    private final JdbcTemplate jdbc;

    public OperationalEvents(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void record(UUID workspace, UUID service, Principal actor, Type type, String subject, String detail) {
        UUID actorId = null;
        String origin = "SYSTEM";
        if (actor != null) {
            var users = jdbc.queryForList("SELECT id FROM users WHERE username = ?", UUID.class, actor.getName());
            actorId = users.isEmpty() ? null : users.getFirst();
            origin = "USER";
        } else if (type == Type.GITHUB_WORKFLOW || type == Type.GITHUB_DEPLOYMENT) {
            origin = "WEBHOOK";
        }
        jdbc.update("""
                INSERT INTO operational_events(workspace_id, service_id, actor_id, origin, event_type, subject, detail)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, workspace, service, actorId, origin, type.name(), subject, detail);
    }

    @Scheduled(initialDelay = 3_600_000, fixedDelay = 3_600_000)
    void prune() {
        jdbc.update("DELETE FROM operational_events WHERE created_at < CURRENT_TIMESTAMP - INTERVAL '90 days'");
    }
}
