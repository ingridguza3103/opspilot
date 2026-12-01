package com.opspilot.intelligence;

import java.security.Principal;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only deterministic preview. No AI calls or state changes, regardless of provider configuration. */
@RestController
@RequestMapping("/api/v1/intelligence")
public class IntelligenceApi {
    private final EvidenceCollector collector;
    private final InsightStore store;
    private final AiBudgetLedger ledger;
    public IntelligenceApi(EvidenceCollector collector, InsightStore store, AiBudgetLedger ledger) {
        this.collector = collector; this.store = store; this.ledger = ledger;
    }

    @GetMapping("/summary")
    public EvidenceCollector.Summary summary(@RequestHeader("X-Workspace-Id") UUID workspace, Principal principal,
            @RequestParam(name = "page", defaultValue = "0") int page) {
        return collector.summary(workspace, principal, page);
    }

    @GetMapping("/history")
    public InsightStore.History history(@RequestHeader("X-Workspace-Id") UUID workspace, Principal principal,
            @RequestParam(name = "page", defaultValue = "0") int page) {
        return store.history(workspace, principal, page);
    }

    @GetMapping("/usage")
    public AiBudgetLedger.Usage usage(@RequestHeader("X-Workspace-Id") UUID workspace, Principal principal) {
        return ledger.usage(workspace, principal);
    }
}
