package com.opspilot.ai;

import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Component;

/** Internal only. Do not expose before persistent quotas and workspace authorization exist. */
@Component
public class AiProviderGateway {
    private final AiProperties properties;
    private final CloudflareAiProvider cloudflare;
    private final OpenRouterAiProvider openrouter;
    private final Semaphore permit = new Semaphore(1);
    AiProviderGateway(AiProperties properties, CloudflareAiProvider cloudflare, OpenRouterAiProvider openrouter) {
        this.properties = properties; this.cloudflare = cloudflare; this.openrouter = openrouter;
    }
    public AiResponse complete(AiRequest request) {
        if (!properties.enabled()) throw new AiProviderException(AiProviderException.Kind.DISABLED);
        if (!permit.tryAcquire()) throw new AiProviderException(AiProviderException.Kind.BUSY);
        try {
            return switch (properties.value("OPSPILOT_AI_PROVIDER", "cloudflare")) {
                case "cloudflare" -> cloudflare.complete(request);
                case "openrouter" -> openrouter.complete(request);
                default -> throw new AiProviderException(AiProviderException.Kind.CONFIGURATION);
            };
        } finally { permit.release(); }
    }
}
