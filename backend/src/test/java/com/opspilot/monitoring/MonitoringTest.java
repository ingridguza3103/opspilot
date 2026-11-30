package com.opspilot.monitoring;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.opspilot.identity.RegistrationRequest;
import com.opspilot.identity.RegistrationService;
import com.opspilot.registry.ServiceRegistry;
import java.util.UUID;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest
@Transactional
class MonitoringTest {
    private final JdbcTemplate jdbc;
    private final RegistrationService registration;
    private final ServiceRegistry registry;
    private final PlatformTransactionManager manager;

    @Autowired
    MonitoringTest(JdbcTemplate jdbc, RegistrationService registration, ServiceRegistry registry, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.registration = registration;
        this.registry = registry;
        this.manager = manager;
    }

    private void add(UUID workspace, String username, String name, String endpoint, boolean enabled) {
        registry.create(workspace, () -> username, new ServiceRegistry.ServiceInput(name, endpoint,
                ServiceRegistry.Environment.PRODUCTION, ServiceRegistry.ServiceType.API, enabled));
    }

    @Test
    void monitorsOnlyApprovedTargetsAndReportsAuthorizedStatistics() throws Exception {
        String username = "test-" + UUID.randomUUID();
        String outsider = "test-" + UUID.randomUUID();
        var account = registration.register(new RegistrationRequest(username, username + "@example.test", "ExamplePassword123!"));
        registration.register(new RegistrationRequest(outsider, outsider + "@example.test", "ExamplePassword123!"));
        UUID workspace = account.workspaceId();
        jdbc.update("DELETE FROM monitoring_samples");
        jdbc.update("DELETE FROM monitoring_cycles");
        jdbc.update("UPDATE monitored_services SET enabled = FALSE");
        add(workspace, username, "A", MonitoringTarget.EXAMPLE.endpoint(), true);
        add(workspace, username, "B", MonitoringTarget.EXAMPLE.endpoint(), true);
        add(workspace, username, "C", "http://127.0.0.1:8080", true);
        add(workspace, username, "D", MonitoringTarget.GITHUB.endpoint(), false);
        add(workspace, username, "E", MonitoringTarget.OPSPILOT.endpoint(), true);
        var probe = mock(MonitoringProbe.class);
        when(probe.check(eq(MonitoringTarget.EXAMPLE), any(Duration.class))).thenReturn(new MonitoringProbe.Result(true, 200, 30));
        when(probe.check(eq(MonitoringTarget.OPSPILOT), any(Duration.class))).thenReturn(new MonitoringProbe.Result(false, null, 50));
        var api = new MonitoringApi(registry, jdbc, true);
        assertEquals("PENDING", api.summary(workspace, () -> username).services().getFirst().state());
        new MonitoringEngine(jdbc, probe, false, manager, Runnable::run).runChecks();
        verifyNoInteractions(probe);
        jdbc.update("INSERT INTO monitoring_samples (target_key, checked_at, healthy, latency_ms) VALUES ('EXAMPLE', CURRENT_TIMESTAMP - INTERVAL '8 days', FALSE, 10)");
        var engine = new MonitoringEngine(jdbc, probe, true, manager, Runnable::run);
        engine.pruneSamples();
        engine.runChecks();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM monitoring_samples", Integer.class));
        jdbc.update("UPDATE monitoring_cycles SET deadline = clock_timestamp() - INTERVAL '1 second', next_attempt = clock_timestamp() - INTERVAL '1 second' WHERE target_key = 'OPSPILOT'");
        engine.runChecks();
        verify(probe, times(1)).check(eq(MonitoringTarget.EXAMPLE), any(Duration.class));
        verify(probe, times(1)).check(eq(MonitoringTarget.OPSPILOT), any(Duration.class));
        verifyNoMoreInteractions(probe);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM monitoring_samples", Integer.class));
        var report = api.summary(workspace, () -> username);
        assertTrue(report.schedulerEnabled());
        assertEquals(5, report.services().size());
        var first = report.services().getFirst();
        assertEquals("UP", first.state());
        assertEquals(1L, first.checks());
        assertEquals(1L, first.successful());
        assertEquals(30.0, first.averageLatencyMs(), 0.001);
        assertNotNull(first.lastChecked());
        assertEquals("UP", report.services().get(1).state());
        assertEquals("UNSUPPORTED", report.services().get(2).state());
        assertEquals("DISABLED", report.services().get(3).state());
        assertEquals("DOWN", report.services().get(4).state());
        assertNull(report.services().get(4).averageLatencyMs());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> api.summary(workspace, () -> outsider)).getStatusCode());
        jdbc.update("UPDATE monitoring_samples SET checked_at = CURRENT_TIMESTAMP - INTERVAL '95 minutes'");
        assertEquals("STALE", api.summary(workspace, () -> username).services().getFirst().state());
        assertEquals("PAUSED", new MonitoringApi(registry, jdbc, false).summary(workspace, () -> username).services().getFirst().state());
    }
    @Test
    void successfulRetryRecordsOneRecoveredCycle() throws Exception {
        String username = "test-" + UUID.randomUUID();
        var account = registration.register(new RegistrationRequest(username, username + "@example.test", "ExamplePassword123!"));
        jdbc.update("DELETE FROM monitoring_samples");
        jdbc.update("DELETE FROM monitoring_cycles");
        jdbc.update("UPDATE monitored_services SET enabled = FALSE");
        add(account.workspaceId(), username, "Budget", MonitoringTarget.BUDGET.endpoint(), true);
        var probe = mock(MonitoringProbe.class);
        when(probe.check(eq(MonitoringTarget.BUDGET), any(Duration.class))).thenReturn(new MonitoringProbe.Result(false, null, 10000),
                new MonitoringProbe.Result(true, 200, 30));
        var engine = new MonitoringEngine(jdbc, probe, true, manager, Runnable::run);
        engine.runChecks();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM monitoring_samples", Integer.class));
        assertEquals("RECOVERING", new MonitoringApi(registry, jdbc, true).summary(account.workspaceId(), () -> username).services().getFirst().state());
        jdbc.update("UPDATE monitoring_cycles SET next_attempt = clock_timestamp() - INTERVAL '1 second' WHERE target_key = 'BUDGET'");
        engine.runChecks();
        engine.runChecks();
        verify(probe, times(2)).check(eq(MonitoringTarget.BUDGET), any(Duration.class));
        var summary = new MonitoringApi(registry, jdbc, true).summary(account.workspaceId(), () -> username).services().getFirst();
        assertEquals("RECOVERED", summary.state());
        assertEquals(1, summary.checks());
        assertEquals(1, summary.successful());
        assertEquals(1, summary.recovered());
        assertNull(summary.averageLatencyMs());
        assertNotNull(summary.averageRecoveryMs());
    }
}
