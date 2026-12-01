package com.opspilot.intelligence;

import com.opspilot.ai.AiProviderException;
import com.opspilot.ai.AiProviderGateway;
import com.opspilot.ai.AiRequest;
import com.opspilot.ai.AiResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Dedicated bounded polling worker. No browser-driven inference, no pending unbounded queue and no retries. */
@Component
class HybridIntelligenceWorker {
    private static final Logger LOG = LoggerFactory.getLogger(HybridIntelligenceWorker.class);
    private static final int MAX_EVIDENCE_BYTES = 6000;
    private static final String QUESTION = "Enrich these verified findings only if useful. Prioritize up to three unconfirmed hypotheses and safe investigation steps. Do not restate the facts as new evidence.";
    private final InsightStore store;
    private final AiBudgetLedger ledger;
    private final AiProviderGateway gateway;
    private final HybridSettings settings;
    private UUID cursor;

    HybridIntelligenceWorker(InsightStore store, AiBudgetLedger ledger, AiProviderGateway gateway, HybridSettings settings) {
        this.store = store; this.ledger = ledger; this.gateway = gateway; this.settings = settings;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000, scheduler = "intelligenceScheduler")
    void run() {
        if (!settings.enabled()) return;
        ledger.expire();
        var batch = store.batch(cursor);
        var candidates = new ArrayList<InsightStore.Captured>(batch.size());
        for (var key : batch) {
            try {
                var captured = store.capture(key);
                if (captured != null && captured.insight().eligibleForEnrichment() && settings.approved(key.workspaceId())) candidates.add(captured);
            } catch (RuntimeException exception) {
                LOG.warn("Operational insight capture failed: {}", exception.getClass().getSimpleName());
            }
        }
        cursor = batch.size() < InsightStore.BATCH_SIZE ? null : batch.getLast().serviceId();
        // Preserve deterministic history for the entire batch before making any remote request.
        store.prune();
        if (!settings.live()) return;
        for (var candidate : candidates) {
            if (enrich(candidate)) break; // At most one inference per tick, including failures.
        }
    }

    static AiRequest requestFor(OperationalInsight insight) {
        String evidence = insight.compactEvidence();
        if (evidence.getBytes(StandardCharsets.UTF_8).length > MAX_EVIDENCE_BYTES) return null;
        return new AiRequest(QUESTION, evidence, insight.evidenceIds());
    }

    boolean enrich(InsightStore.Captured captured) {
        if (!settings.live() || !settings.approved(captured.workspaceId()) || !captured.insight().eligibleForEnrichment()) return false;
        var sample = captured.insight().facts().latestSample();
        if (sample == null || sample.checkedAt().isBefore(Instant.now().minus(RuleEngine.STALE_AFTER))) return false;
        var request = requestFor(captured.insight());
        if (request == null) return false;
        var reservation = ledger.reserve(captured);
        if (reservation == null) return false;
        AiResponse response = null;
        String failure = null;
        try {
            response = gateway.complete(request);
        } catch (AiProviderException exception) {
            failure = exception.kind().name();
        } catch (RuntimeException exception) {
            failure = "INTERNAL_ERROR";
        }
        // Failure to store the result never causes a new provider attempt. The lease expires conservatively.
        ledger.finish(reservation, response, failure);
        return true;
    }
}
