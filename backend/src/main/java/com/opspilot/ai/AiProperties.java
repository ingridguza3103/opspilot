package com.opspilot.ai;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
class AiProperties {
    private final Environment env;
    AiProperties(Environment env) { this.env = env; }
    boolean enabled() { return flag("OPSPILOT_AI_ENABLED"); }
    boolean flag(String key) { return env.getProperty(key, Boolean.class, false); }
    String value(String key, String fallback) { return env.getProperty(key, fallback); }
    int bounded(String key, int fallback, int min, int max) {
        int value = env.getProperty(key, Integer.class, fallback);
        if (value < min || value > max) throw new AiProviderException(AiProviderException.Kind.CONFIGURATION);
        return value;
    }
}
