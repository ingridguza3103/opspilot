package com.opspilot.intelligence;

import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Operator configuration. All workspaces are eligible by default; live AI remains opt-in. */
@Component
class HybridSettings {
    static final String MODEL = "@cf/openai/gpt-oss-120b";
    static final int RESERVATION = 500;
    private final Environment env;
    private final boolean allWorkspaces;
    private final Set<UUID> approved;

    HybridSettings(Environment env) {
        this.env = env;
        String scope = env.getProperty("OPSPILOT_AI_APPROVED_WORKSPACES", "*").strip();
        allWorkspaces = "*".equals(scope);
        approved = allWorkspaces ? Set.of() : parseWorkspaces(scope);
    }

    boolean enabled() { return flag("OPSPILOT_INTELLIGENCE_ENABLED"); }
    boolean approved(UUID workspace) { return workspace != null && (allWorkspaces || approved.contains(workspace)); }
    boolean live() {
        return enabled() && flag("OPSPILOT_AI_ENABLED")
                && "cloudflare".equals(env.getProperty("OPSPILOT_AI_PROVIDER", "cloudflare"))
                && MODEL.equals(env.getProperty("OPSPILOT_AI_CLOUDFLARE_MODEL", MODEL))
                && outputBudgetValid();
    }
    int globalLimit() { return limit("OPSPILOT_AI_GLOBAL_DAILY_LIMIT", 10); }
    int workspaceLimit() { return limit("OPSPILOT_AI_WORKSPACE_DAILY_LIMIT", 5); }
    int neuronLimit() { return limit("OPSPILOT_AI_DAILY_NEURON_BUDGET", 5000); }
    private boolean outputBudgetValid() {
        int tokens = number("OPSPILOT_AI_MAX_OUTPUT_TOKENS", 1536);
        return tokens >= 128 && tokens <= 1536;
    }
    private int limit(String name, int maximum) {
        int value = number(name, maximum);
        return value >= 0 && value <= maximum ? value : 0;
    }
    private int number(String name, int fallback) {
        try { return Integer.parseInt(env.getProperty(name, Integer.toString(fallback))); }
        catch (NumberFormatException exception) { return -1; }
    }
    private boolean flag(String name) { return "true".equalsIgnoreCase(env.getProperty(name, "false")); }
    private static Set<UUID> parseWorkspaces(String value) {
        try {
            return Arrays.stream(value.split(",")).map(String::strip).filter(item -> !item.isEmpty())
                    .map(UUID::fromString).collect(Collectors.toUnmodifiableSet());
        } catch (IllegalArgumentException exception) {
            return Set.of(); // Fail closed on any malformed allowlist entry.
        }
    }
}
