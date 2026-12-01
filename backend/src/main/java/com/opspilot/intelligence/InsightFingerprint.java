package com.opspilot.intelligence;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** State transitions are distinct from inference deduplication. No wall-clock observation time in either key. */
final class InsightFingerprint {
    private InsightFingerprint() {}

    static String state(OperationalInsight insight) {
        var facts = insight.facts();
        var sample = facts.latestSample();
        return digest("state-v1", facts.configurationSince(), facts.health(), facts.schedulerEnabled(), facts.sampleWindowTruncated(),
                insight.findings().stream().map(OperationalInsight.Finding::code).sorted().toList(),
                Math.min(3, facts.consecutiveRecordedFailures()), facts.recordedFailureTypes().stream().sorted().toList(),
                sample == null ? null : sample.httpStatus(), sample == null ? null : sample.failure(),
                (facts.health() == OperationalInsight.Health.RECOVERED || facts.health() == OperationalInsight.Health.FAILED) && sample != null ? sample.id() : null,
                facts.activeIncident(), facts.latestDeployment(), facts.precedingSuccessfulDeployment(), facts.latestSuccessfulWorkflow(),
                insight.enrichmentReason());
    }

    static String enrichment(OperationalInsight insight) {
        var facts = insight.facts();
        var sample = facts.latestSample();
        var incident = facts.activeIncident();
        if (!insight.eligibleForEnrichment() || incident == null || sample == null) {
            throw new IllegalArgumentException("Insight not eligible");
        }
        return digest("enrichment-v1", facts.configurationSince(), incident.id(), incident.severity(), insight.enrichmentReason(),
                facts.recordedFailureTypes().stream().sorted().toList(), sample.failure(), sample.httpStatus(),
                facts.precedingSuccessfulDeployment(), facts.latestDeployment());
    }

    private static String digest(Object... values) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (Object value : values) {
                byte[] bytes = Objects.toString(value, "null").getBytes(StandardCharsets.UTF_8);
                digest.update(java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
