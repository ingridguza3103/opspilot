package com.opspilot.intelligence;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Deterministic output. The enrichment decision is advisory, never permission to call a provider. */
public record OperationalInsight(UUID serviceId, String serviceName, String environment, Instant observedAt,
        Facts facts, List<Evidence> evidence, List<Finding> findings, EnrichmentReason enrichmentReason) {
    public OperationalInsight {
        evidence = List.copyOf(evidence);
        findings = List.copyOf(findings);
    }
    public enum Health { DISABLED, UNSUPPORTED, PAUSED, NO_SAMPLES, STALE, HEALTHY, RECOVERED, FAILED }
    public enum Severity { INFO, LOW, MEDIUM, HIGH, CRITICAL }
    public enum Code {
        MONITORING_DISABLED, MONITORING_UNSUPPORTED, MONITORING_PAUSED, NO_MONITORING_SAMPLES, STALE_MONITORING,
        HEALTHY_CHECKS, DELAYED_RECOVERY, FAILED_CHECK, REPEATED_FAILED_CHECKS, ACTIVE_INCIDENT,
        FAILED_DEPLOYMENT, DEPLOYMENT_TEMPORAL_CORRELATION, DEPLOYMENT_AFTER_OBSERVED_FAILURE,
        CI_WITHOUT_RECORDED_DEPLOYMENT, LATENCY_INCREASE
    }
    public enum EnrichmentReason { NOT_ELIGIBLE, RECENT_DEPLOYMENT_CORRELATION, PERSISTENT_AMBIGUOUS_FAILURE, MIXED_FAILURE_SIGNALS }
    public record LatencyTrend(int recentCount, int baselineCount, double recentAverageMs, double baselineAverageMs, boolean elevated) {}
    public record Facts(Health health, boolean schedulerEnabled, Instant configurationSince, Instant windowStart,
            boolean sampleWindowTruncated, int scheduledChecks, int successfulChecks, Double finalAvailabilityPercent,
            Double initialSuccessPercent, Double averageFirstAttemptLatencyMs, int recoveredChecks,
            EvidenceSnapshot.Sample latestSample, int consecutiveRecordedFailures, Instant firstObservedFailure, List<EvidenceSnapshot.Failure> recordedFailureTypes,
            EvidenceSnapshot.Incident activeIncident, EvidenceSnapshot.Release latestDeployment,
            EvidenceSnapshot.Release precedingSuccessfulDeployment, Long precedingDeploymentLagSeconds,
            EvidenceSnapshot.Release latestSuccessfulWorkflow, LatencyTrend latencyTrend) {
        public Facts { recordedFailureTypes = List.copyOf(recordedFailureTypes); }
    }
    public record Evidence(String id, String text, List<String> sourceIds) {
        public Evidence { sourceIds = List.copyOf(sourceIds); }
    }
    public record Finding(Code code, Severity severity, String summary, String recommendation, List<String> evidenceIds) {
        public Finding { evidenceIds = List.copyOf(evidenceIds); }
    }

    public boolean eligibleForEnrichment() { return enrichmentReason != EnrichmentReason.NOT_ELIGIBLE; }
    public Set<String> evidenceIds() {
        return evidence.stream().map(Evidence::id).collect(Collectors.toUnmodifiableSet());
    }
    /** Only generated text, canonical IDs, enums and measured values. Never names, URLs, titles, actors or secrets. */
    public String compactEvidence() {
        return evidence.stream().map(item -> item.id() + ": " + item.text()).collect(Collectors.joining("\n"))
                + "\nMatched rule findings:\n" + findings.stream().map(item -> item.code().name() + " ["
                        + String.join(", ", item.evidenceIds()) + "]: " + item.summary() + " Runbook: " + item.recommendation())
                        .collect(Collectors.joining("\n"))
                + "\nEnrichment reason: " + enrichmentReason.name();
    }
}
