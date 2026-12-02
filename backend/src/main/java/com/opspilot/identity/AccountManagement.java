package com.opspilot.identity;

import com.opspilot.security.AccountPrincipal;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Account mutations are scoped to the authenticated user, never a caller-supplied user ID. */
@Service
public class AccountManagement {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final WorkspaceAccess access;

    public AccountManagement(JdbcTemplate jdbc, PasswordEncoder passwords, WorkspaceAccess access) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.access = access;
    }

    @Transactional
    public void changeEmail(Principal principal, String currentPassword, String email) {
        UUID id = verify(principal, currentPassword);
        String normalized = email.toLowerCase(Locale.ROOT);
        if (normalized.length() > 254) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email too long");
        try {
            jdbc.update("UPDATE users SET email = ?, credential_revision = credential_revision + 1 WHERE id = ?", normalized, id);
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already in use");
        }
        revokeSessions(principal);
    }

    @Transactional
    public void changePassword(Principal principal, String currentPassword, String newPassword) {
        UUID id = verify(principal, currentPassword);
        if (newPassword.getBytes(StandardCharsets.UTF_8).length > 72 || newPassword.equals(currentPassword)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a different password within 72 UTF-8 bytes");
        }
        jdbc.update("UPDATE users SET password_hash = ?, credential_revision = credential_revision + 1 WHERE id = ?", passwords.encode(newPassword), id);
        revokeSessions(principal);
    }

    @Transactional
    public void delete(Principal principal, String currentPassword) {
        UUID id = verify(principal, currentPassword);
        // Lock owned workspaces before checking memberships. A concurrent membership insert needs a FK lock.
        jdbc.queryForList("SELECT id FROM workspaces WHERE created_by = ? ORDER BY id FOR UPDATE", UUID.class, id);
        boolean shared = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM workspaces w JOIN workspace_members m ON m.workspace_id = w.id
                    WHERE w.created_by = ? AND m.user_id <> ?)
                OR EXISTS (SELECT 1 FROM workspace_members m JOIN workspaces w ON w.id = m.workspace_id
                    WHERE m.user_id = ? AND m.role = 'OWNER' AND w.created_by <> ?)
                """, Boolean.class, id, id, id, id));
        if (shared) throw new ResponseStatusException(HttpStatus.CONFLICT, "Shared workspace ownership prevents deletion");
        revokeSessions(principal);
        jdbc.update("DELETE FROM workspaces WHERE created_by = ?", id);
        jdbc.update("DELETE FROM users WHERE id = ?", id);
    }

    @Transactional
    public void renameWorkspace(UUID workspace, Principal principal, String name) {
        // Owners alone may change workspace identity.
        if (access.require(workspace, principal, false) != WorkspaceRole.OWNER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (jdbc.update("UPDATE workspaces SET name = ? WHERE id = ?", name.strip(), workspace) != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private UUID verify(Principal principal, String currentPassword) {
        var identity = AccountPrincipal.require(principal);
        if (currentPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var accounts = jdbc.query("SELECT id, password_hash FROM users WHERE id = ? AND username = ? AND credential_revision = ? AND enabled FOR UPDATE",
                (rs, row) -> new Credential(rs.getObject("id", UUID.class), rs.getString("password_hash")), identity.accountId(), identity.getUsername(), identity.revision());
        if (accounts.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var account = accounts.getFirst();
        if (!passwords.matches(currentPassword, account.hash())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return account.id();
    }

    private void revokeSessions(Principal principal) {
        jdbc.update("DELETE FROM spring_session WHERE principal_name = ?", principal.getName());
    }

    private record Credential(UUID id, String hash) {
        @Override public String toString() { return "Credential[redacted]"; }
    }
}
