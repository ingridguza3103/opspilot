package com.opspilot.incidents;

import com.opspilot.operations.OperationalEvents;

import static org.junit.jupiter.api.Assertions.*;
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
class IncidentTest {
    private final JdbcTemplate jdbc;
    private final RegistrationService registration;
    private final ServiceRegistry registry;
    private final IncidentApi api;

    @Autowired
    IncidentTest(JdbcTemplate jdbc, RegistrationService registration, ServiceRegistry registry, IncidentApi api) {
        this.jdbc = jdbc; this.registration = registration; this.registry = registry; this.api = api;
    }

    @Test
    void detectsDeduplicatesAcknowledgesAndResolves() {
        String username = "test-" + UUID.randomUUID();
        var account = registration.register(new RegistrationRequest(username, username + "@example.test", "ExamplePassword123!"));
        var service = registry.create(account.workspaceId(), () -> username, new ServiceRegistry.ServiceInput("Example", "https://example.com", ServiceRegistry.Environment.PRODUCTION, ServiceRegistry.ServiceType.API, true));
        jdbc.update("DELETE FROM monitoring_samples");
        var engine = new IncidentEngine(jdbc, true, new OperationalEvents(jdbc));
        var workspace = account.workspaceId();
        api.rule(workspace, () -> username, new IncidentApi.RuleInput(service.id(), 2, IncidentApi.Severity.HIGH, true));
        jdbc.update("INSERT INTO monitoring_samples(target_key, healthy, latency_ms) VALUES ('EXAMPLE', FALSE, 10)");
        engine.evaluate();
        assertEquals(0, api.summary(workspace, () -> username).activeIncidents());
        sample(false);
        new IncidentEngine(jdbc, false, new OperationalEvents(jdbc)).evaluate();
        engine.evaluate(); engine.evaluate();
        assertEquals(0, api.summary(workspace, () -> username).activeIncidents());
        jdbc.update("INSERT INTO monitoring_samples(target_key, healthy, latency_ms, adaptive, manual) VALUES ('EXAMPLE', FALSE, 10, TRUE, TRUE)");
        engine.evaluate();
        assertEquals(0, api.summary(workspace, () -> username).activeIncidents());
        sample(false); engine.evaluate(); engine.evaluate();
        var report = api.summary(workspace, () -> username);
        assertEquals(1, report.activeIncidents()); assertEquals(1, report.unreadAlerts());
        var id = report.incidents().getFirst().id();
        api.transition(workspace, () -> username, new IncidentApi.Change(id, IncidentApi.Action.ACKNOWLEDGE));
        api.read(workspace, () -> username, new IncidentApi.ReadAlert(report.alerts().getFirst().id()));
        assertEquals("ACKNOWLEDGED", api.summary(workspace, () -> username).incidents().getFirst().status());
        sample(true); engine.evaluate();
        assertEquals(0, api.summary(workspace, () -> username).activeIncidents());
        assertEquals("RESOLVED", api.summary(workspace, () -> username).incidents().getFirst().status());
        sample(false); engine.evaluate(); sample(false); engine.evaluate();
        var next = api.summary(workspace, () -> username).incidents().stream().filter(i -> i.status().equals("OPEN")).findFirst().orElseThrow();
        api.transition(workspace, () -> username, new IncidentApi.Change(next.id(), IncidentApi.Action.RESOLVE));
        assertEquals(0, api.summary(workspace, () -> username).activeIncidents());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> api.summary(UUID.randomUUID(), () -> username)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> api.transition(workspace, () -> username, new IncidentApi.Change(UUID.randomUUID(), IncidentApi.Action.RESOLVE))).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> api.read(workspace, () -> username, new IncidentApi.ReadAlert(-1L))).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> api.rule(workspace, () -> username, new IncidentApi.RuleInput(UUID.randomUUID(), 2, IncidentApi.Severity.LOW, true))).getStatusCode());
        jdbc.update("UPDATE workspace_members SET role = 'VIEWER' WHERE workspace_id = ?", workspace);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () -> api.rule(workspace, () -> username, new IncidentApi.RuleInput(service.id(), 2, IncidentApi.Severity.LOW, true))).getStatusCode());
    }

    private void sample(boolean healthy) {
        jdbc.update("INSERT INTO monitoring_samples(target_key, healthy, latency_ms, adaptive) VALUES ('EXAMPLE', ?, 10, TRUE)", healthy);
    }
}
