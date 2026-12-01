package com.opspilot.intelligence;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class HybridSettingsTest {
    @Test void operatorControlsAreFailClosedAndCannotRaiseSafetyCeilings() {
        var workspace = UUID.randomUUID();
        var env = new MockEnvironment();
        var defaults = new HybridSettings(env);
        assertFalse(defaults.enabled());
        assertFalse(defaults.live());
        assertTrue(defaults.approved(workspace));
        assertTrue(defaults.approved(UUID.randomUUID()));
        assertEquals(10, defaults.globalLimit());
        assertEquals(5, defaults.workspaceLimit());
        assertEquals(5000, defaults.neuronLimit());
        env.setProperty("OPSPILOT_INTELLIGENCE_ENABLED", "true");
        env.setProperty("OPSPILOT_AI_ENABLED", "true");
        env.setProperty("OPSPILOT_AI_APPROVED_WORKSPACES", workspace.toString());
        var enabled = new HybridSettings(env);
        assertTrue(enabled.live());
        assertTrue(enabled.approved(workspace));
        assertFalse(enabled.approved(UUID.randomUUID()));
        env.setProperty("OPSPILOT_AI_PROVIDER", "openrouter");
        assertFalse(enabled.live());
        env.setProperty("OPSPILOT_AI_PROVIDER", "cloudflare");
        env.setProperty("OPSPILOT_AI_CLOUDFLARE_MODEL", "@cf/openai/gpt-oss-20b");
        assertFalse(enabled.live());
        env.setProperty("OPSPILOT_AI_CLOUDFLARE_MODEL", HybridSettings.MODEL);
        env.setProperty("OPSPILOT_AI_MAX_OUTPUT_TOKENS", "1537");
        assertFalse(enabled.live());
        env.setProperty("OPSPILOT_AI_MAX_OUTPUT_TOKENS", "invalid");
        assertFalse(enabled.live());
        env.setProperty("OPSPILOT_AI_MAX_OUTPUT_TOKENS", "1024");
        assertTrue(enabled.live());
        env.setProperty("OPSPILOT_AI_GLOBAL_DAILY_LIMIT", "11");
        env.setProperty("OPSPILOT_AI_WORKSPACE_DAILY_LIMIT", "-1");
        env.setProperty("OPSPILOT_AI_DAILY_NEURON_BUDGET", "invalid");
        assertEquals(0, enabled.globalLimit());
        assertEquals(0, enabled.workspaceLimit());
        assertEquals(0, enabled.neuronLimit());
        env.setProperty("OPSPILOT_AI_APPROVED_WORKSPACES", workspace + ",bad-id");
        assertFalse(new HybridSettings(env).approved(workspace));
    }

    @Test void publicEligibilityIsDefaultAndOperatorCanRestrictOrDisableIt() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var env = new MockEnvironment();
        env.setProperty("OPSPILOT_INTELLIGENCE_ENABLED", "true");
        env.setProperty("OPSPILOT_AI_ENABLED", "true");
        var defaults = new HybridSettings(env);
        assertTrue(defaults.live());
        assertTrue(defaults.approved(first));
        assertTrue(defaults.approved(second));
        env.setProperty("OPSPILOT_AI_APPROVED_WORKSPACES", " * ");
        var publicScope = new HybridSettings(env);
        assertTrue(publicScope.approved(first));
        assertTrue(publicScope.approved(second));
        assertFalse(publicScope.approved(null));
        env.setProperty("OPSPILOT_AI_APPROVED_WORKSPACES", first.toString());
        var restricted = new HybridSettings(env);
        assertTrue(restricted.approved(first));
        assertFalse(restricted.approved(second));
        env.setProperty("OPSPILOT_AI_APPROVED_WORKSPACES", "");
        assertFalse(new HybridSettings(env).approved(first));
        env.setProperty("OPSPILOT_AI_APPROVED_WORKSPACES", "*," + first);
        assertFalse(new HybridSettings(env).approved(first));
        env.setProperty("OPSPILOT_AI_APPROVED_WORKSPACES", "*");
        env.setProperty("OPSPILOT_AI_ENABLED", "false");
        assertFalse(new HybridSettings(env).live());
    }

    @Test void fingerprintsIgnoreClockAndRoutineHealthySamplesButDifferentiateFailureSignals() {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        var service = new EvidenceSnapshot.Service(UUID.randomUUID(), "Example", "PRODUCTION", true, true, now.minusSeconds(86400));
        var incident = new EvidenceSnapshot.Incident(UUID.randomUUID(), "OPEN", EvidenceSnapshot.IncidentSeverity.HIGH, now.minusSeconds(600));
        var healthy = new EvidenceSnapshot.Sample(1, now.minusSeconds(60), true, 200, 30, 1, null, EvidenceSnapshot.Failure.NONE);
        var healthy2 = new EvidenceSnapshot.Sample(2, now, true, 200, 80, 1, null, EvidenceSnapshot.Failure.NONE);
        var first = evaluate(service, now, List.of(healthy), null);
        var second = evaluate(service, now.plusSeconds(5), List.of(healthy2, healthy), null);
        assertEquals(InsightFingerprint.state(first), InsightFingerprint.state(second));
        assertThrows(IllegalArgumentException.class, () -> InsightFingerprint.enrichment(first));
        var failed = new EvidenceSnapshot.Sample(3, now.minusSeconds(180), false, 503, 50, 1, null, EvidenceSnapshot.Failure.HTTP_STATUS);
        var failed2 = new EvidenceSnapshot.Sample(4, now.minusSeconds(120), false, 503, 50, 1, null, EvidenceSnapshot.Failure.HTTP_STATUS);
        var failed3 = new EvidenceSnapshot.Sample(5, now.minusSeconds(60), false, 503, 50, 1, null, EvidenceSnapshot.Failure.HTTP_STATUS);
        var failed4 = new EvidenceSnapshot.Sample(6, now, false, 503, 50, 1, null, EvidenceSnapshot.Failure.HTTP_STATUS);
        var failure = evaluate(service, now, List.of(failed3, failed2, failed), incident);
        var repeated = evaluate(service, now.plusSeconds(5), List.of(failed4, failed3, failed2, failed), incident);
        assertTrue(failure.eligibleForEnrichment());
        assertNotEquals(InsightFingerprint.state(failure), InsightFingerprint.state(repeated));
        assertEquals(InsightFingerprint.enrichment(failure), InsightFingerprint.enrichment(repeated));
        var different = new EvidenceSnapshot.Sample(7, now, false, 200, 50, 1, null, EvidenceSnapshot.Failure.NOT_READY);
        assertNotEquals(InsightFingerprint.enrichment(failure), InsightFingerprint.enrichment(evaluate(service, now, List.of(different, failed3, failed2, failed), incident)));
    }
    private static OperationalInsight evaluate(EvidenceSnapshot.Service service, Instant now, List<EvidenceSnapshot.Sample> samples, EvidenceSnapshot.Incident incident) {
        return RuleEngine.evaluate(new EvidenceSnapshot(service, now, new EvidenceSnapshot.SampleWindow(service.configurationSince(), false, samples),
                true, incident, null, null, null));
    }
}
