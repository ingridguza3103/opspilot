package com.opspilot.ai;

import java.util.List;

public record AiResponse(String provider, String model, Analysis analysis, Usage usage, long latencyMs) {
    public record Analysis(String summary, List<Hypothesis> hypotheses, List<String> recommendations, List<String> limitations) {
        public Analysis {
            hypotheses = List.copyOf(hypotheses);
            recommendations = List.copyOf(recommendations);
            limitations = List.copyOf(limitations);
        }
    }
    public record Hypothesis(String description, List<String> evidenceIds) {
        public Hypothesis { evidenceIds = List.copyOf(evidenceIds); }
    }
    public record Usage(Long inputTokens, Long outputTokens, Double neurons, Double cost) {}
}
