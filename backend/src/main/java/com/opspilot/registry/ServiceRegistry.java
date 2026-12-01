package com.opspilot.registry;

import com.opspilot.operations.OperationalEvents;
import com.opspilot.operations.OperationalEvents.Type;

import com.opspilot.identity.WorkspaceAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.security.Principal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/services")
public class ServiceRegistry {
    private static final String COLUMNS = "id, name, endpoint, environment, service_type, enabled";
    private final JdbcTemplate jdbc;
    private final WorkspaceAccess access;
    private final OperationalEvents events;

    public ServiceRegistry(JdbcTemplate jdbc, WorkspaceAccess access, OperationalEvents events) {
        this.jdbc = jdbc;
        this.access = access;
        this.events = events;
    }

    public enum Environment { PRODUCTION, STAGING, DEVELOPMENT }
    public enum ServiceType { HTTP, API, WEBSITE }
    public record ServiceInput(@NotBlank @Size(max = 100) String name,
            @NotBlank @Size(max = 2048) String endpoint, @NotNull Environment environment,
            @NotNull ServiceType type, @NotNull Boolean enabled) {}
    public record ServiceResponse(UUID id, String name, String endpoint, Environment environment,
            ServiceType type, boolean enabled) {}

    @GetMapping
    @Transactional(readOnly = true)
    public List<ServiceResponse> list(@PathVariable UUID workspaceId, Principal principal) {
        authorize(workspaceId, principal, false);
        return jdbc.query("SELECT " + COLUMNS + " FROM monitored_services WHERE workspace_id = ? ORDER BY name, id",
                ServiceRegistry::mapRow, workspaceId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ServiceResponse create(@PathVariable UUID workspaceId, Principal principal, @Valid @RequestBody ServiceInput input) {
        authorize(workspaceId, principal, true);
        validateEndpoint(input.endpoint());
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO monitored_services (id, workspace_id, name, endpoint, environment, service_type, enabled) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    id, workspaceId, input.name().strip(), input.endpoint().strip(), input.environment().name(), input.type().name(), input.enabled());
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Service name already exists", exception);
        }
        events.record(workspaceId, id, principal, Type.SERVICE_CREATED, input.name().strip(), "Service registered");
        return response(id, input);
    }

    @PutMapping("/{serviceId}")
    @Transactional
    public ServiceResponse update(@PathVariable UUID workspaceId, @PathVariable UUID serviceId,
            Principal principal, @Valid @RequestBody ServiceInput input) {
        authorize(workspaceId, principal, true);
        validateEndpoint(input.endpoint());
        try {
            requireFound(jdbc.update("UPDATE monitored_services SET name = ?, endpoint = ?, environment = ?, service_type = ?, enabled = ? WHERE workspace_id = ? AND id = ?",
                    input.name().strip(), input.endpoint().strip(), input.environment().name(), input.type().name(), input.enabled(), workspaceId, serviceId));
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Service name already exists", exception);
        }
        events.record(workspaceId, serviceId, principal, Type.SERVICE_UPDATED, input.name().strip(), "Service configuration updated");
        return response(serviceId, input);
    }

    @DeleteMapping("/{serviceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void delete(@PathVariable UUID workspaceId, @PathVariable UUID serviceId, Principal principal) {
        authorize(workspaceId, principal, true);
        var names = jdbc.queryForList("SELECT name FROM monitored_services WHERE workspace_id = ? AND id = ? FOR UPDATE", String.class, workspaceId, serviceId);
        if (names.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        jdbc.update("UPDATE github_integrations SET active = FALSE WHERE workspace_id = ? AND service_id = ?", workspaceId, serviceId);
        requireFound(jdbc.update("DELETE FROM monitored_services WHERE workspace_id = ? AND id = ?", workspaceId, serviceId));
        events.record(workspaceId, serviceId, principal, Type.SERVICE_DELETED, names.getFirst(), "Service removed");
    }

    private void authorize(UUID workspaceId, Principal principal, boolean write) {
        access.require(workspaceId, principal, write);
    }

    private static void validateEndpoint(String endpoint) {
        try {
            URI uri = URI.create(endpoint.strip());
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                    || uri.getRawQuery() != null || uri.getPort() > 65535 || uri.getPort() == 0) {
                throw new IllegalArgumentException("Invalid endpoint");
            }
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use an HTTP(S) URL without credentials, query or fragment", exception);
        }
    }

    private static void requireFound(int rows) {
        if (rows == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static ServiceResponse response(UUID id, ServiceInput input) {
        return new ServiceResponse(id, input.name().strip(), input.endpoint().strip(), input.environment(), input.type(), input.enabled());
    }

    private static ServiceResponse mapRow(ResultSet row, int rowNumber) throws SQLException {
        return new ServiceResponse(row.getObject("id", UUID.class), row.getString("name"), row.getString("endpoint"),
                Environment.valueOf(row.getString("environment")), ServiceType.valueOf(row.getString("service_type")), row.getBoolean("enabled"));
    }
}
