package com.opspilot.identity;

import com.opspilot.security.AccountPrincipal;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class WorkspaceAccess {
    private final JdbcTemplate jdbc;

    public WorkspaceAccess(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public WorkspaceRole require(UUID workspace, Principal principal, boolean write) {
        if (principal == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var roles = principal instanceof Authentication ? authenticatedRoles(workspace, AccountPrincipal.require(principal))
            : jdbc.queryForList("""
                SELECT m.role FROM workspace_members m JOIN users u ON u.id = m.user_id
                WHERE m.workspace_id = ? AND u.username = ? AND u.enabled
                """, String.class, workspace, principal.getName());
        if (roles.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var role = WorkspaceRole.valueOf(roles.getFirst());
        if (write && role != WorkspaceRole.OWNER && role != WorkspaceRole.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return role;
    }
    // HTTP requests are bound to an immutable account ID and credential revision. Plain Principal
    // is retained for trusted internal invocations (e.g. direct service integration tests).
    private java.util.List<String> authenticatedRoles(UUID workspace, AccountPrincipal account) {
        return jdbc.queryForList("""
                SELECT m.role FROM workspace_members m JOIN users u ON u.id = m.user_id
                WHERE m.workspace_id = ? AND u.id = ? AND u.credential_revision = ? AND u.enabled
                """, String.class, workspace, account.accountId(), account.revision());
    }
}
