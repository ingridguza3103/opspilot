package com.opspilot.ai;

import java.net.URI;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

abstract class ChatProvider implements AiProvider {
    private final AiHttpClient http;
    final AiProperties properties;
    private final ObjectMapper json = new ObjectMapper();
    ChatProvider(AiHttpClient http, AiProperties properties) { this.http = http; this.properties = properties; }
    abstract URI endpoint();
    abstract String token();
    abstract String model();
    abstract void configure(Map<String, Object> payload);
    @Override public AiResponse complete(AiRequest request) {
        if (!properties.enabled()) throw new AiProviderException(AiProviderException.Kind.DISABLED);
        String model = model();
        String token = token();
        if (token.isBlank()) throw new AiProviderException(AiProviderException.Kind.CONFIGURATION);
        var payload = new java.util.LinkedHashMap<String, Object>();
        payload.put("model", model);
        payload.put("messages", List.of(Map.of("role", "system", "content", AiResponseValidator.SYSTEM),
                Map.of("role", "user", "content", json.writeValueAsString(Map.of("question", request.question(), "evidence", request.evidence(), "evidenceIds", request.evidenceIds())))));
        payload.put("max_tokens", properties.bounded("OPSPILOT_AI_MAX_OUTPUT_TOKENS", 1536, 128, 4096));
        configure(payload);
        long started = System.nanoTime();
        var reply = http.post(endpoint(), token, json.writeValueAsString(payload), properties.bounded("OPSPILOT_AI_TIMEOUT_SECONDS", 45, 5, 90));
        if (reply.status() != 200) throw new AiProviderException(status(reply.status()));
        try {
            var root = json.readTree(reply.body());
            var choice = root.path("choices").path(0);
            if (!model.equals(root.path("model").asText()) || !"stop".equals(choice.path("finish_reason").asText())) throw AiResponseValidator.invalid();
            var content = choice.path("message").path("content");
            if (!content.isTextual()) throw AiResponseValidator.invalid();
            var usage = root.path("usage");
            return new AiResponse(name(), model, AiResponseValidator.parse(content.asText(), request.evidenceIds()),
                    new AiResponse.Usage(integer(usage.path("prompt_tokens")), integer(usage.path("completion_tokens")),
                            decimal(usage.path("neurons")), decimal(usage.path("cost"))), (System.nanoTime() - started) / 1_000_000);
        } catch (RuntimeException exception) { throw AiResponseValidator.invalid(); }
    }
    static AiProviderException.Kind status(int code) {
        if (code == 401 || code == 403) return AiProviderException.Kind.AUTHENTICATION;
        if (code == 429) return AiProviderException.Kind.RATE_LIMIT;
        if (code >= 500) return AiProviderException.Kind.UNAVAILABLE;
        return AiProviderException.Kind.REJECTED;
    }
    private static Long integer(JsonNode value) { return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() >= 0 ? value.asLong() : null; }
    private static Double decimal(JsonNode value) { return value.isNumber() && Double.isFinite(value.asDouble()) && value.asDouble() >= 0 ? value.asDouble() : null; }
}
