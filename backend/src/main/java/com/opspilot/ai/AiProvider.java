package com.opspilot.ai;

public interface AiProvider {
    String name();
    AiResponse complete(AiRequest request);
}
