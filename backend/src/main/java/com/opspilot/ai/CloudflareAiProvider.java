package com.opspilot.ai;

import java.net.URI;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class CloudflareAiProvider extends ChatProvider {
    CloudflareAiProvider(AiHttpClient http, AiProperties properties) { super(http, properties); }
    @Override public String name() { return "cloudflare"; }
    @Override URI endpoint() {
        String account = properties.value("CLOUDFLARE_ACCOUNT_ID", "");
        if (!account.matches("[a-fA-F0-9]{32}")) throw new AiProviderException(AiProviderException.Kind.CONFIGURATION);
        return URI.create("https://api.cloudflare.com/client/v4/accounts/" + account + "/ai/v1/chat/completions");
    }
    @Override String token() { return properties.value("CLOUDFLARE_API_TOKEN", ""); }
    @Override String model() {
        String value = properties.value("OPSPILOT_AI_CLOUDFLARE_MODEL", "@cf/openai/gpt-oss-120b");
        if (!Set.of("@cf/openai/gpt-oss-20b", "@cf/openai/gpt-oss-120b").contains(value)) throw new AiProviderException(AiProviderException.Kind.CONFIGURATION);
        return value;
    }
    @Override void configure(Map<String, Object> payload) { payload.put("response_format", Map.of("type", "json_object")); }
}
