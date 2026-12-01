package com.opspilot.intelligence;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** A bounded snapshot of observations, not proof of an underlying cause. No raw operational text. */
public record EvidenceSnapshot(Service service, Instant observedAt, SampleWindow window, boolean schedulerEnabled,
        Incident activeIncident, Release latestDeployment, Release precedingSuccessfulDeployment, Release latestSuccessfulWorkflow) {
    public record Service(UUID id, String name, String environment, boolean enabled, boolean supported, Instant configurationSince) {}
    public enum Failure { NONE, HTTP_STATUS, TIMEOUT, TRANSPORT, UNEXPECTED_CONTENT_TYPE, INVALID_JSON, NOT_READY, BODY_TOO_LARGE, UNKNOWN }
    public enum IncidentSeverity { LOW, MEDIUM, HIGH, CRITICAL, UNKNOWN }
    public enum ReleaseStatus { SUCCESS, FAILURE, ERROR, OTHER }
    public enum ReleaseSource { GITHUB, MANUAL }
    public enum ReleaseKind { DEPLOYMENT, WORKFLOW }
    public record Sample(long id, Instant checkedAt, boolean healthy, Integer httpStatus, long latencyMs,
                         int attempts, Long recoveryMs, Failure failure) {}
    public record Incident(UUID id, String status, IncidentSeverity severity, Instant openedAt) {}
    public record Release(UUID id, ReleaseKind kind, ReleaseSource source, ReleaseStatus status, Instant occurredAt) {}

    public record SampleWindow(Instant start, boolean truncated, List<Sample> samples) {
        public SampleWindow {
            samples = samples.stream().sorted(Comparator.comparing(Sample::checkedAt).thenComparingLong(Sample::id).reversed()).toList();
        }
        public Sample latest() { return samples.isEmpty() ? null : samples.getFirst(); }
        public List<Sample> failureStreak() { return samples.stream().takeWhile(sample -> !sample.healthy()).toList(); }
        public Instant firstObservedFailure() {
            var streak = failureStreak();
            return streak.isEmpty() ? null : streak.getLast().checkedAt();
        }
    }
}
