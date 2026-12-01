package com.opspilot.deployments;

import com.opspilot.operations.OperationalEvents;
import com.opspilot.operations.OperationalEvents.Type;

import com.opspilot.identity.WorkspaceAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/deployments")
public class DeploymentApi {
    private static final String WORKSPACE = "X-Workspace-Id";
    private final JdbcTemplate jdbc;
    private final WorkspaceAccess access;
    private final GitHubSecrets secrets;
    private final OperationalEvents events;

    public DeploymentApi(JdbcTemplate jdbc, WorkspaceAccess access, GitHubSecrets secrets, OperationalEvents events) {
        this.jdbc = jdbc; this.access = access; this.secrets = secrets; this.events = events;
    }

    public record Service(UUID id, String name) {}
    public record Integration(UUID id, String repository, UUID serviceId, String serviceName, boolean active, Instant lastReceivedAt) {}
    public record Deployment(UUID id, String serviceName, String source, String kind, String repository, String title,
                             String branch, String commitSha, String environment, String status, String conclusion, Instant occurredAt) {}
    public record Report(boolean githubEnabled, List<Integration> integrations, List<Service> services, List<Deployment> records) {}
    public record IntegrationInput(@NotBlank @Size(max = 200) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_.-]{1,100}") String repository,
                                   @NotNull UUID serviceId) {}
    public record Credential(UUID integrationId, String secret) {}
    public record Revoke(@NotNull UUID integrationId) {}
    public enum ManualStatus { IN_PROGRESS, SUCCESS, FAILURE }
    public record ManualInput(@NotNull UUID serviceId, @NotBlank @Size(max = 200) String title,
                              @Size(max = 200) String branch, @Pattern(regexp = "(?:[a-fA-F0-9]{7,64})?") String commitSha,
                              @NotNull ManualStatus status) {}

    @GetMapping("/summary")
    @Transactional(readOnly = true)
    public Report summary(@RequestHeader(WORKSPACE) UUID workspace, Principal principal) {
        access.require(workspace, principal, false);
        var services = jdbc.query("SELECT id, name FROM monitored_services WHERE workspace_id = ? ORDER BY name, id",
                (row, n) -> new Service(row.getObject("id", UUID.class), row.getString("name")), workspace);
        var integrations = jdbc.query("""
                SELECT g.id, g.repository, g.service_id, s.name, g.active, g.last_received_at
                FROM github_integrations g LEFT JOIN monitored_services s ON s.id = g.service_id
                WHERE g.workspace_id = ? ORDER BY g.repository LIMIT 100
                """, (row, n) -> {
                    var received = row.getTimestamp("last_received_at");
                    return new Integration(row.getObject("id", UUID.class), row.getString("repository"), row.getObject("service_id", UUID.class),
                            row.getString("name"), row.getBoolean("active"), received == null ? null : received.toInstant());
                }, workspace);
        var records = jdbc.query("""
                SELECT id, service_name, source, kind, repository, title, branch, commit_sha, environment, status, conclusion, occurred_at
                FROM deployment_records WHERE workspace_id = ? ORDER BY occurred_at DESC, id LIMIT 100
                """, (row, n) -> new Deployment(row.getObject("id", UUID.class), row.getString("service_name"), row.getString("source"),
                row.getString("kind"), row.getString("repository"), row.getString("title"), row.getString("branch"), row.getString("commit_sha"),
                row.getString("environment"), row.getString("status"), row.getString("conclusion"), row.getTimestamp("occurred_at").toInstant()), workspace);
        return new Report(secrets.enabled(), integrations, services, records);
    }

    @PostMapping("/integrations")
    @Transactional
    public ResponseEntity<Credential> integrate(@RequestHeader(WORKSPACE) UUID workspace, Principal principal, @Valid @RequestBody IntegrationInput input) {
        access.require(workspace, principal, true);
        secrets.requireEnabled();
        requireService(workspace, input.serviceId());
        // Serialize integration allocation within a workspace; cap even revoked rows.
        jdbc.queryForObject("SELECT id FROM workspaces WHERE id = ? FOR UPDATE", UUID.class, workspace);
        String repository = input.repository().toLowerCase(Locale.ROOT);
        var existing = jdbc.queryForList("SELECT id FROM github_integrations WHERE workspace_id = ? AND repository = ?", UUID.class, workspace, repository);
        if (existing.isEmpty() && jdbc.queryForObject("SELECT COUNT(*) FROM github_integrations WHERE workspace_id = ?", Long.class, workspace) >= 10) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Workspace integration limit reached");
        }
        UUID id = existing.isEmpty() ? UUID.randomUUID() : existing.getFirst();
        String secret = secrets.newSecret();
        jdbc.update("""
                INSERT INTO github_integrations(id, workspace_id, service_id, repository, secret_ciphertext)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (workspace_id, repository) DO UPDATE SET
                    service_id = EXCLUDED.service_id, secret_ciphertext = EXCLUDED.secret_ciphertext, active = TRUE, last_received_at = NULL
                """, id, workspace, input.serviceId(), repository, secrets.encrypt(id, secret));
        events.record(workspace, input.serviceId(), principal, Type.INTEGRATION_CONFIGURED, repository,
                existing.isEmpty() ? "Repository integration created" : "Repository credential rotated");
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(new Credential(id, secret));
    }

    @PostMapping("/integrations/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void revoke(@RequestHeader(WORKSPACE) UUID workspace, Principal principal, @Valid @RequestBody Revoke input) {
        access.require(workspace, principal, true);
        if (jdbc.update("UPDATE github_integrations SET active = FALSE WHERE id = ? AND workspace_id = ?", input.integrationId(), workspace) == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        String repository = jdbc.queryForObject("SELECT repository FROM github_integrations WHERE id = ? AND workspace_id = ?", String.class, input.integrationId(), workspace);
        events.record(workspace, null, principal, Type.INTEGRATION_REVOKED, repository, "Webhook disabled");
    }

    @PostMapping("/manual")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public void record(@RequestHeader(WORKSPACE) UUID workspace, Principal principal, @Valid @RequestBody ManualInput input) {
        access.require(workspace, principal, true);
        String name = requireService(workspace, input.serviceId());
        jdbc.queryForObject("SELECT id FROM workspaces WHERE id = ? FOR UPDATE", UUID.class, workspace);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM deployment_records WHERE workspace_id = ? AND source = 'MANUAL' AND occurred_at >= CURRENT_TIMESTAMP - INTERVAL '24 hours'", Long.class, workspace) >= 30)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        jdbc.update("""
                INSERT INTO deployment_records(id, workspace_id, service_id, service_name, source, kind, title, branch, commit_sha, status, occurred_at)
                VALUES (?, ?, ?, ?, 'MANUAL', 'DEPLOYMENT', ?, ?, ?, ?, CURRENT_TIMESTAMP)
                """, UUID.randomUUID(), workspace, input.serviceId(), name, input.title().strip(), input.branch(), input.commitSha(), input.status().name());
        events.record(workspace, input.serviceId(), principal, Type.DEPLOYMENT_RECORDED, name, "User-reported release: " + input.status().name());
    }

    private String requireService(UUID workspace, UUID service) {
        var names = jdbc.queryForList("SELECT name FROM monitored_services WHERE workspace_id = ? AND id = ?", String.class, workspace, service);
        if (names.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return names.getFirst();
    }
}
