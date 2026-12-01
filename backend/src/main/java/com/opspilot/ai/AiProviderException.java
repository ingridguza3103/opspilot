package com.opspilot.ai;

public final class AiProviderException extends RuntimeException {
    public enum Kind { DISABLED, CONFIGURATION, BUSY, AUTHENTICATION, RATE_LIMIT, UNAVAILABLE, REJECTED, TIMEOUT, TRANSPORT, INVALID_RESPONSE }
    private final Kind kind;
    AiProviderException(Kind kind) { super("AI provider: " + kind.name()); this.kind = kind; }
    public Kind kind() { return kind; }
}
