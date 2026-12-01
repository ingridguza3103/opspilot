package com.opspilot.operations;

import static org.junit.jupiter.api.Assertions.*;
import com.opspilot.deployments.DeploymentApi;
import com.opspilot.identity.RegistrationRequest;
import com.opspilot.identity.RegistrationService;
import com.opspilot.registry.ServiceRegistry;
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
class OperationsTest {
    private final JdbcTemplate jdbc;
    private final RegistrationService registration;
    private final ServiceRegistry registry;
    private final DeploymentApi deployments;
    private final OperationsApi operations;
    private final OperationalEvents events;

    @Autowired
    OperationsTest(JdbcTemplate jdbc, RegistrationService registration, ServiceRegistry registry,
                   DeploymentApi deployments, OperationsApi operations, OperationalEvents events) {
        this.jdbc = jdbc; this.registration = registration; this.registry = registry;
        this.deployments = deployments; this.operations = operations; this.events = events;
    }

    @Test
    void recordsActorHistoryAndCorrelatesOnlyPrecedingDeployments() {
        String username = "test-" + UUID.randomUUID();
        var account = registration.register(new RegistrationRequest(username, username + "@example.test", "ExamplePassword123!"));
        UUID workspace = account.workspaceId();
        var service = registry.create(workspace, () -> username,
                new ServiceRegistry.ServiceInput("Example", "https://example.com", ServiceRegistry.Environment.PRODUCTION, ServiceRegistry.ServiceType.API, true));
        deployments.record(workspace, () -> username, new DeploymentApi.ManualInput(service.id(), "Verified release", "main", "abcdef0", DeploymentApi.ManualStatus.SUCCESS));
        UUID incident = UUID.randomUUID();
        jdbc.update("INSERT INTO incidents(id, workspace_id, service_id, service_name, severity, status, opened_at) VALUES (?, ?, ?, 'Example', 'HIGH', 'OPEN', CURRENT_TIMESTAMP + INTERVAL '10 seconds')", incident, workspace, service.id());
        jdbc.update("INSERT INTO deployment_records(id,workspace_id,service_id,service_name,source,kind,title,status,occurred_at) VALUES (?, ?, ?, 'Example','GITHUB','WORKFLOW','CI only','SUCCESS',CURRENT_TIMESTAMP + INTERVAL '5 seconds')", UUID.randomUUID(), workspace, service.id());
        var report = operations.summary(workspace, () -> username);
        assertTrue(report.events().stream().anyMatch(event -> event.type().equals("SERVICE_CREATED") && event.actorName().equals(username)));
        assertTrue(report.events().stream().anyMatch(event -> event.type().equals("DEPLOYMENT_RECORDED")));
        var correlation = report.correlations().getFirst();
        assertEquals(incident, correlation.incidentId());
        assertEquals("Verified release", correlation.deploymentTitle());
        assertEquals(10, correlation.lagSeconds());
        assertEquals("MANUAL", correlation.source());
        registry.delete(workspace, service.id(), () -> username);
        assertTrue(operations.summary(workspace, () -> username).events().stream().anyMatch(event -> event.type().equals("SERVICE_DELETED")));
        assertEquals(incident, operations.summary(workspace, () -> username).correlations().getFirst().incidentId());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> operations.summary(UUID.randomUUID(), () -> username)).getStatusCode());
        jdbc.update("UPDATE operational_events SET created_at = CURRENT_TIMESTAMP - INTERVAL '91 days' WHERE workspace_id = ?", workspace);
        events.prune();
        assertTrue(operations.summary(workspace, () -> username).events().isEmpty());
    }
}
