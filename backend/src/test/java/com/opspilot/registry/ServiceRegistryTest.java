package com.opspilot.registry;

import static org.junit.jupiter.api.Assertions.*;
import com.opspilot.identity.RegistrationRequest;
import com.opspilot.identity.RegistrationService;
import java.security.Principal;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest
@Transactional
class ServiceRegistryTest {
    private final ServiceRegistry registry;
    private final RegistrationService registration;
    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;

    @Autowired
    ServiceRegistryTest(ServiceRegistry registry, RegistrationService registration, JdbcTemplate jdbc, EntityManager entityManager) {
        this.registry = registry;
        this.registration = registration;
        this.jdbc = jdbc;
        this.entityManager = entityManager;
    }

    private static ServiceRegistry.ServiceInput input(String name, String endpoint, boolean enabled) {
        return new ServiceRegistry.ServiceInput(name, endpoint, ServiceRegistry.Environment.PRODUCTION, ServiceRegistry.ServiceType.API, enabled);
    }

    @Test
    void managesServicesAndEnforcesWorkspaceIsolation() {
        String username = "test-" + UUID.randomUUID();
        String outsider = "test-" + UUID.randomUUID();
        var account = registration.register(new RegistrationRequest(username, username + "@example.test", "ExamplePassword123!"));
        var other = registration.register(new RegistrationRequest(outsider, outsider + "@example.test", "ExamplePassword123!"));
        UUID workspace = account.workspaceId();
        Principal owner = () -> username;
        Principal stranger = () -> outsider;
        var valid = input("API", "https://example.test/health", true);
        assertTrue(registry.list(workspace, owner).isEmpty());
        var created = registry.create(workspace, owner, valid);
        assertEquals(created, registry.list(workspace, owner).getFirst());
        assertTrue(registry.list(other.workspaceId(), stranger).isEmpty());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> registry.list(workspace, stranger)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> registry.delete(other.workspaceId(), created.id(), stranger)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> registry.create(workspace, owner, input("Bad", "ftp://example.test", true))).getStatusCode());
        var updated = registry.update(workspace, created.id(), owner, input("API updated", "https://example.test/ready", false));
        assertFalse(updated.enabled());
        assertEquals(updated, registry.list(workspace, owner).getFirst());
        registry.delete(workspace, created.id(), owner);
        assertTrue(registry.list(workspace, owner).isEmpty());
        jdbc.update("UPDATE workspace_members SET role = 'VIEWER' WHERE workspace_id = ? AND user_id = ?", workspace, account.userId());
        entityManager.clear();
        assertTrue(registry.list(workspace, owner).isEmpty());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () -> registry.create(workspace, owner, valid)).getStatusCode());
    }
}
