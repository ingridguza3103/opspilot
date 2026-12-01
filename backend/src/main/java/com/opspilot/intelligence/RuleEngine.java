package com.opspilot.intelligence;

import static com.opspilot.intelligence.OperationalInsight.Code.*;
import static com.opspilot.intelligence.OperationalInsight.Severity.*;

import com.opspilot.intelligence.EvidenceSnapshot.Failure;
import com.opspilot.intelligence.EvidenceSnapshot.IncidentSeverity;
import com.opspilot.intelligence.EvidenceSnapshot.ReleaseStatus;
import com.opspilot.intelligence.EvidenceSnapshot.Sample;
import com.opspilot.intelligence.OperationalInsight.EnrichmentReason;
import com.opspilot.intelligence.OperationalInsight.Evidence;
import com.opspilot.intelligence.OperationalInsight.Facts;
import com.opspilot.intelligence.OperationalInsight.Finding;
import com.opspilot.intelligence.OperationalInsight.Health;
import com.opspilot.intelligence.OperationalInsight.LatencyTrend;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Pure Java rules; no database, clock, networking or inference dependencies. */
public final class RuleEngine {
    public static final Duration STALE_AFTER = Duration.ofMinutes(90);
    public static final Duration CORRELATION_WINDOW = Duration.ofHours(2);
    private static final String UNKNOWN = "unknown";
    private RuleEngine() {}

    public static OperationalInsight evaluate(EvidenceSnapshot snapshot) {
        Facts facts = facts(snapshot);
        var findings = new ArrayList<Finding>();
        findings.add(monitoringFinding(facts));
        incidentFinding(facts, findings);
        deploymentFindings(facts, findings);
        if (facts.latencyTrend() != null && facts.latencyTrend().elevated()) {
            findings.add(finding(LATENCY_INCREASE, MEDIUM,
                    "The mean latency of the latest three healthy first-attempt checks is at least twice the earlier baseline and at least 100 ms higher.",
                    "Compare load and dependency latency over the two observed groups; this is not proof of an outage.", "E8"));
        }
        return new OperationalInsight(snapshot.service().id(), snapshot.service().name(), snapshot.service().environment(),
                snapshot.observedAt(), facts, evidence(facts, snapshot.window(), snapshot.observedAt()), findings, escalation(facts));
    }

    private static Facts facts(EvidenceSnapshot snapshot) {
        var window = snapshot.window();
        var samples = window.samples();
        var latest = window.latest();
        int count = samples.size();
        int healthy = (int) samples.stream().filter(Sample::healthy).count();
        int first = (int) samples.stream().filter(RuleEngine::firstAttemptHealthy).count();
        Double latency = first == 0 ? null : samples.stream().filter(RuleEngine::firstAttemptHealthy).mapToLong(Sample::latencyMs).average().orElseThrow();
        int recovered = (int) samples.stream().filter(sample -> sample.healthy() && sample.attempts() > 1).count();
        Health health = health(snapshot);
        var firstFailure = window.firstObservedFailure();
        var preceding = snapshot.precedingSuccessfulDeployment();
        Long lag = firstFailure == null || preceding == null ? null : Duration.between(preceding.occurredAt(), firstFailure).getSeconds();
        // Do not accept a mismatched kind/status or a record after the first observed failure.
        if (lag == null || preceding.occurredAt().isAfter(firstFailure)
                || Duration.between(preceding.occurredAt(), firstFailure).compareTo(CORRELATION_WINDOW) > 0
                || preceding.kind() != EvidenceSnapshot.ReleaseKind.DEPLOYMENT || preceding.status() != ReleaseStatus.SUCCESS
                || preceding.occurredAt().isBefore(snapshot.service().configurationSince())) {
            preceding = null;
            lag = null;
        }
        return new Facts(health, snapshot.schedulerEnabled(), snapshot.service().configurationSince(), window.start(), window.truncated(), count, healthy,
                percentage(healthy, count), percentage(first, count), latency, recovered, latest, window.failureStreak().size(), firstFailure,
                window.failureStreak().stream().map(Sample::failure).distinct().toList(),
                snapshot.activeIncident(), snapshot.latestDeployment(), preceding, lag, snapshot.latestSuccessfulWorkflow(), latencyTrend(samples, health));
    }

    private static Double percentage(int numerator, int denominator) {
        return denominator == 0 ? null : 100.0 * numerator / denominator;
    }

    private static boolean firstAttemptHealthy(Sample sample) { return sample.healthy() && sample.attempts() == 1; }

    private static Health health(EvidenceSnapshot snapshot) {
        if (!snapshot.service().enabled()) return Health.DISABLED;
        if (!snapshot.service().supported()) return Health.UNSUPPORTED;
        if (!snapshot.schedulerEnabled()) return Health.PAUSED;
        Sample latest = snapshot.window().latest();
        if (latest == null) return Health.NO_SAMPLES;
        if (latest.checkedAt().isBefore(snapshot.observedAt().minus(STALE_AFTER))) return Health.STALE;
        if (!latest.healthy()) return Health.FAILED;
        return latest.attempts() > 1 ? Health.RECOVERED : Health.HEALTHY;
    }

    private static LatencyTrend latencyTrend(List<Sample> samples, Health health) {
        if (health != Health.HEALTHY || samples.size() < 6 || !samples.subList(0, 3).stream().allMatch(RuleEngine::firstAttemptHealthy)) return null;
        var earlier = samples.subList(3, samples.size()).stream().filter(RuleEngine::firstAttemptHealthy).toList();
        if (earlier.size() < 3) return null;
        double recent = samples.subList(0, 3).stream().mapToLong(Sample::latencyMs).average().orElseThrow();
        double baseline = earlier.stream().mapToLong(Sample::latencyMs).average().orElseThrow();
        return new LatencyTrend(3, earlier.size(), recent, baseline, recent >= 2 * baseline && recent - baseline >= 100);
    }

    private static Finding monitoringFinding(Facts facts) {
        return switch (facts.health()) {
            case DISABLED -> finding(MONITORING_DISABLED, INFO, "Monitoring is disabled for this registration; current health is not assessed.", "Enable monitoring if this service should be observed.", "E1");
            case UNSUPPORTED -> finding(MONITORING_UNSUPPORTED, INFO, "The registered endpoint is not an approved monitoring target.", "Use an operator-approved target to obtain scheduled observations.", "E1");
            case PAUSED -> finding(MONITORING_PAUSED, INFO, "The monitoring scheduler is paused; recorded checks are historical observations.", "Verify scheduler configuration before interpreting current health.", "E1");
            case NO_SAMPLES -> finding(NO_MONITORING_SAMPLES, INFO, "No eligible scheduled checks are recorded for the current configuration and window. Health is unknown.", "Wait for the next scheduled check or review monitoring configuration.", "E1", "E2");
            case STALE -> finding(STALE_MONITORING, MEDIUM, "The latest scheduled observation is older than 90 minutes. Current health is unknown.", "Check the scheduler and obtain a fresh observation.", "E1", "E2");
            case HEALTHY -> finding(HEALTHY_CHECKS, INFO, "The latest completed scheduled check passed on its first attempt.", "Continue monitoring; one check does not prove complete application health.", "E1", "E2");
            case RECOVERED -> finding(DELAYED_RECOVERY, LOW, "The latest scheduled cycle succeeded after more than one attempt. A cold start is not confirmed.", "Track recurring delayed recovery and inspect hosting startup evidence if the pattern persists.", "E1", "E2");
            case FAILED -> failureFinding(facts);
        };
    }

    private static Finding failureFinding(Facts facts) {
        boolean repeated = facts.consecutiveRecordedFailures() >= 2;
        return finding(repeated ? REPEATED_FAILED_CHECKS : FAILED_CHECK, repeated ? HIGH : MEDIUM,
                facts.consecutiveRecordedFailures() + " consecutive recorded scheduled check failure(s). This does not establish a continuous outage or root cause.",
                runbook(facts.latestSample().failure()), "E2", "E3");
    }

    private static String runbook(Failure failure) {
        return switch (failure) {
            case HTTP_STATUS -> "Inspect the reported HTTP status, readiness configuration and application logs.";
            case TIMEOUT -> "Check hosting responsiveness, request timing and network connectivity; do not assume a cold start.";
            case TRANSPORT -> "Check name resolution, TLS and connectivity; no specific transport cause is confirmed.";
            case NOT_READY -> "Inspect the readiness contract and required dependencies. The exact failing dependency is not stored here.";
            case UNEXPECTED_CONTENT_TYPE, INVALID_JSON, BODY_TOO_LARGE -> "Check the readiness response format, size and endpoint contract.";
            case NONE, UNKNOWN -> "Collect application and hosting diagnostics to explain the failed check.";
        };
    }

    private static void incidentFinding(Facts facts, List<Finding> findings) {
        var incident = facts.activeIncident();
        if (incident != null) {
            var severity = switch (incident.severity()) {
                case CRITICAL -> CRITICAL;
                case HIGH -> HIGH;
                case LOW -> LOW;
                case MEDIUM, UNKNOWN -> MEDIUM;
            };
            findings.add(finding(ACTIVE_INCIDENT, severity, "An active incident is recorded independently of the latest check result.",
                    "Review incident history and verify the current scope before changing its status.", "E4"));
        }
    }

    private static void deploymentFindings(Facts facts, List<Finding> findings) {
        var deployment = facts.latestDeployment();
        if (deployment != null && (deployment.status() == ReleaseStatus.FAILURE || deployment.status() == ReleaseStatus.ERROR)) {
            findings.add(finding(FAILED_DEPLOYMENT, MEDIUM, "The latest matching deployment record reports failure or error. This alone does not establish service degradation.",
                    "Inspect deployment logs and compare with scheduled checks.", "E5", "E2"));
        }
        if (facts.precedingSuccessfulDeployment() != null) {
            findings.add(finding(DEPLOYMENT_TEMPORAL_CORRELATION, MEDIUM,
                    "A matching successful deployment record precedes the first observed failed check in this recorded streak by " + facts.precedingDeploymentLagSeconds() + " seconds. Timing is not causation.",
                    "Review release changes and pre/post-release observations; verify whether the deployment affected the monitored endpoint.", "E3", "E6"));
        }
        if (deployment != null && facts.firstObservedFailure() != null && deployment.occurredAt().isAfter(facts.firstObservedFailure())) {
            findings.add(finding(DEPLOYMENT_AFTER_OBSERVED_FAILURE, INFO,
                    "The latest matching deployment event was recorded after the first observed failure. This ordering does not establish a preceding-deployment correlation; the release may have started earlier.",
                    "Investigate the period before this deployment; later changes may still affect the incident.", "E3", "E5"));
        }
        if (facts.latestSuccessfulWorkflow() != null && deployment == null) {
            findings.add(finding(CI_WITHOUT_RECORDED_DEPLOYMENT, INFO,
                    "A successful CI workflow is recorded, but no matching deployment record is present in the selected window.",
                    "Verify production release status independently; CI completion is not deployment confirmation.", "E5", "E7"));
        }
    }

    private static EnrichmentReason escalation(Facts facts) {
        var incident = facts.activeIncident();
        if (facts.health() != Health.FAILED || facts.consecutiveRecordedFailures() < 2 || incident == null
                || incident.openedAt().isBefore(facts.configurationSince()) || facts.sampleWindowTruncated()
                || (incident.severity() != IncidentSeverity.HIGH && incident.severity() != IncidentSeverity.CRITICAL)) {
            return EnrichmentReason.NOT_ELIGIBLE;
        }
        if (facts.precedingSuccessfulDeployment() != null) return EnrichmentReason.RECENT_DEPLOYMENT_CORRELATION;
        if (facts.recordedFailureTypes().size() > 1) return EnrichmentReason.MIXED_FAILURE_SIGNALS;
        if (facts.consecutiveRecordedFailures() >= 3 && ambiguousFailure(facts.latestSample())) return EnrichmentReason.PERSISTENT_AMBIGUOUS_FAILURE;
        return EnrichmentReason.NOT_ELIGIBLE;
    }

    private static boolean ambiguousFailure(Sample sample) {
        return sample.failure() == Failure.UNKNOWN || sample.failure() == Failure.NOT_READY
                || (sample.failure() == Failure.HTTP_STATUS && sample.httpStatus() != null && sample.httpStatus() >= 500);
    }

    private static List<Evidence> evidence(Facts facts, EvidenceSnapshot.SampleWindow window, Instant observedAt) {
        return List.of(
                evidence("E1", "Monitoring observation=" + facts.health() + "; scheduler enabled=" + facts.schedulerEnabled()
                        + "; window starts=" + facts.windowStart() + "; observed at=" + observedAt + "; scheduled checks=" + facts.scheduledChecks()
                        + "; final successes=" + facts.successfulChecks() + "; final observed availability percent=" + format(facts.finalAvailabilityPercent())
                        + "; initial success percent=" + format(facts.initialSuccessPercent()) + "; recovered cycles=" + facts.recoveredChecks()
                        + "; mean healthy first-attempt latency ms=" + format(facts.averageFirstAttemptLatencyMs())
                        + "; truncated window=" + facts.sampleWindowTruncated(), sampleIds(window.samples())),
                sampleEvidence(facts.latestSample()),
                evidence("E3", "Consecutive recorded failures=" + facts.consecutiveRecordedFailures() + "; first observed failure in streak=" + Objects.toString(facts.firstObservedFailure(), UNKNOWN) + "; recorded failure types=" + facts.recordedFailureTypes() + ". Actual onset and continuity are unconfirmed.", sampleIds(window.failureStreak())),
                incidentEvidence(facts.activeIncident(), facts.configurationSince()),
                releaseEvidence("E5", "Latest matching deployment record", facts.latestDeployment(), "No matching record in window; deployment unconfirmed."),
                releaseEvidence("E6", "Successful deployment record within two hours before first observed failure (lag seconds=" + Objects.toString(facts.precedingDeploymentLagSeconds(), UNKNOWN) + ")", facts.precedingSuccessfulDeployment(), "No such matching record observed."),
                releaseEvidence("E7", "Latest successful CI workflow", facts.latestSuccessfulWorkflow(), "No successful CI workflow recorded in window."),
                latencyEvidence(facts.latencyTrend()),
                evidence("E9", "Shared approved-endpoint observations, scheduled completed cycles only, current registration/configuration window (up to 24h and 100 samples). No application logs, dependency details or raw readiness bodies. Release records are reported events, not independent runtime verification. Root cause unconfirmed."));
    }

    private static Evidence sampleEvidence(Sample sample) {
        if (sample == null) return evidence("E2", "No eligible completed scheduled sample.");
        return evidence("E2", "Latest completed sample at " + sample.checkedAt() + "; healthy=" + sample.healthy()
                + "; HTTP status=" + Objects.toString(sample.httpStatus(), "none") + "; final failure classification=" + sample.failure()
                + "; attempts=" + sample.attempts() + "; last-attempt latency ms=" + sample.latencyMs()
                + "; recovery ms=" + Objects.toString(sample.recoveryMs(), UNKNOWN), Long.toString(sample.id()));
    }

    private static Evidence incidentEvidence(EvidenceSnapshot.Incident incident, Instant configuredAt) {
        if (incident == null) return evidence("E4", "No active incident recorded for this service.");
        return evidence("E4", "Active incident status=" + incident.status() + "; severity=" + incident.severity() + "; opened=" + incident.openedAt() + "; predates current configuration=" + incident.openedAt().isBefore(configuredAt), incident.id().toString());
    }

    private static Evidence releaseEvidence(String id, String label, EvidenceSnapshot.Release release, String absent) {
        if (release == null) return evidence(id, absent);
        return evidence(id, label + ": kind=" + release.kind() + "; status=" + release.status()
                + "; source=" + release.source() + "; timestamp=" + release.occurredAt(), release.id().toString());
    }

    private static Evidence latencyEvidence(LatencyTrend trend) {
        if (trend == null) return evidence("E8", "No eligible recent-versus-earlier latency comparison.");
        return evidence("E8", "Healthy first-attempt latency: latest " + trend.recentCount() + " mean ms=" + format(trend.recentAverageMs())
                + "; earlier " + trend.baselineCount() + " mean ms=" + format(trend.baselineAverageMs()) + "; rule threshold exceeded=" + trend.elevated());
    }

    private static String[] sampleIds(List<Sample> samples) {
        return samples.stream().map(sample -> Long.toString(sample.id())).toArray(String[]::new);
    }

    private static String format(Double number) { return number == null ? UNKNOWN : String.format(Locale.ROOT, "%.2f", number); }
    private static Evidence evidence(String id, String text, String... sources) { return new Evidence(id, text, List.of(sources)); }
    private static Finding finding(OperationalInsight.Code code, OperationalInsight.Severity severity, String summary, String recommendation, String... ids) {
        return new Finding(code, severity, summary, recommendation, List.of(ids));
    }
}
