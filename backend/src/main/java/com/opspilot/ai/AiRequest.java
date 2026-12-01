package com.opspilot.ai;

import java.util.Set;

/** Only sanitized, workspace-authorized evidence may be supplied by future callers. */
public record AiRequest(String question, String evidence, Set<String> evidenceIds) {
    public AiRequest {
        if (question == null || question.isBlank() || question.length() > 2000
                || evidence == null || evidence.length() > 12000 || evidenceIds == null || evidenceIds.size() > 100)
            throw new IllegalArgumentException("Invalid AI context bounds");
        evidenceIds = Set.copyOf(evidenceIds);
        if (evidenceIds.stream().anyMatch(id -> !id.matches("E[1-9][0-9]{0,2}")))
            throw new IllegalArgumentException("Invalid evidence identifier");
    }
}
