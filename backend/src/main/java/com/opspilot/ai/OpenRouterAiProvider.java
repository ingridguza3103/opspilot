package com.opspilot.ai;

import java.net.URI;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class OpenRouterAiProvider extends ChatProvider {
    OpenRouterAiProvider(AiHttpClient http, AiProperties properties) { super(http, properties); }
    @Override public String name() { return "openrouter"; }
    @Override URI endpoint() { return URI.create("https://openrouter.ai/api/v1/chat/completions"); }
    @Override String token() { return properties.value("OPENROUTER_API_KEY", ""); }
    @Override String model() {
        if (!properties.flag("OPSPILOT_AI_OPENROUTER_ENABLED")) throw new AiProviderException(AiProviderException.Kind.DISABLED);
        String value = properties.value("OPSPILOT_AI_OPENROUTER_MODEL", "");
        if (!value.matches("[a-zA-Z0-9._-]+/[a-zA-Z0-9._-]+:free")) throw new AiProviderException(AiProviderException.Kind.CONFIGURATION);
        return value;
    }
    @Override void configure(Map<String, Object> payload) {
        payload.put("response_format", Map.of("type", "json_schema", "json_schema", Map.of("name", "diagnostic_analysis", "strict", true,
                "schema", new ObjectMapper().readTree(AiResponseValidator.SCHEMA))));
        payload.put("provider", Map.of("require_parameters", true, "data_collection", "deny", "allow_fallbacks", false,
                "max_price", Map.of("prompt", 0, "completion", 0)));
    }
}
