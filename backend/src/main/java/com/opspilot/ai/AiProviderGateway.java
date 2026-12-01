package com.opspilot.ai;

import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Component;

/** Internal inference boundary; callers must enforce persistent quotas and workspace authorization. */
@Component
public class AiProviderGateway {
    private final AiProperties properties;
    private final CloudflareAiProvider cloudflare;
    private final Semaphore permit = new Semaphore(1);
    AiProviderGateway(AiProperties properties, CloudflareAiProvider cloudflare) {
        this.properties = properties; this.cloudflare = cloudflare;
    }
    public AiResponse complete(AiRequest request) {
        if (!properties.enabled()) throw new AiProviderException(AiProviderException.Kind.DISABLED);
        if (!permit.tryAcquire()) throw new AiProviderException(AiProviderException.Kind.BUSY);
        try {
            if (!"cloudflare".equals(properties.value("OPSPILOT_AI_PROVIDER", "cloudflare"))) {
                throw new AiProviderException(AiProviderException.Kind.CONFIGURATION);
            }
            return cloudflare.complete(request);
        } finally { permit.release(); }
    }
}
