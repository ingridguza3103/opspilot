package com.opspilot.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.ObjectMapper;

class AiFoundationTest {
    private static final String VALID = """
        {"summary":"Readiness failed", "hypotheses":[{"description":"Check dependencies", "evidenceIds":["E1"]}],
        "recommendations":["Inspect logs"],"limitations":["No logs supplied"]}
        """;
    private final MockEnvironment env = new MockEnvironment();
    private final AiProperties properties = new AiProperties(env);
    private final AiHttpClient http = mock(AiHttpClient.class);
    private final CloudflareAiProvider cf = new CloudflareAiProvider(http, properties);
    private final OpenRouterAiProvider or = new OpenRouterAiProvider(http, properties);
    private final AiProviderGateway gateway = new AiProviderGateway(properties, cf, or);
    private final AiRequest request = new AiRequest("Investigate", "E1: readiness returned 503", Set.of("E1"));

    @Test void disabledAndMisconfiguredNeverCallRemote() {
        assertEquals(AiProviderException.Kind.DISABLED, assertThrows(AiProviderException.class, () -> gateway.complete(request)).kind());
        env.setProperty("OPSPILOT_AI_ENABLED", "true");
        assertEquals(AiProviderException.Kind.CONFIGURATION, assertThrows(AiProviderException.class, () -> gateway.complete(request)).kind());
        env.setProperty("OPSPILOT_AI_PROVIDER", "other");
        assertThrows(AiProviderException.class, () -> gateway.complete(request));
        verifyNoInteractions(http);
    }
    @Test void validatesShapeAndReferences() {
        assertEquals("Readiness failed", AiResponseValidator.parse(VALID, Set.of("E1")).summary());
        assertEquals("Readiness failed", AiResponseValidator.parse("```json\n" + VALID + "```", Set.of("E1")).summary());
        for (String invalid : new String[]{"{}", "null", VALID.replace("E1", "E99"), VALID.replace("\"Inspect logs\"", "42"), VALID + "{}", VALID.replace("\"Readiness failed\"", "\"\"" )}) {
            assertEquals(AiProviderException.Kind.INVALID_RESPONSE, assertThrows(AiProviderException.class, () -> AiResponseValidator.parse(invalid, Set.of("E1"))).kind());
        }
        assertThrows(IllegalArgumentException.class, () -> new AiRequest("", "", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new AiRequest("q", "", Set.of("bad")));
    }
    @Test void rejectsFabricatedReferencesInAllProseFieldsAndDuplicateKeys() {
        for (String invalid : new String[]{
                VALID.replace("Readiness failed", "Readiness failed E777"),
                VALID.replace("Check dependencies", "Check E999"),
                VALID.replace("Inspect logs", "Inspect e777"),
                VALID.replace("No logs supplied", "Missing E999"),
                VALID.replace("\"Inspect logs\"", "\"a\",\"b\",\"c\",\"d\""),
                VALID.replace("\"summary\":", "\"summary\":\"Duplicate\",\"summary\":")}) {
            assertEquals(AiProviderException.Kind.INVALID_RESPONSE,
                    assertThrows(AiProviderException.class, () -> AiResponseValidator.parse(invalid, Set.of("E1"))).kind());
        }
        var empty = AiResponseValidator.parse("""
                {"summary":"Healthy (E1)","hypotheses":[],"recommendations":[],"limitations":[]}
                """, Set.of("E1"));
        assertTrue(empty.hypotheses().isEmpty());
    }
    private void configureCloudflare() {
        env.setProperty("OPSPILOT_AI_ENABLED", "true");
        env.setProperty("CLOUDFLARE_ACCOUNT_ID", "0123456789abcdef0123456789abcdef");
        env.setProperty("CLOUDFLARE_API_TOKEN", "test-token");
        env.setProperty("OPSPILOT_AI_CLOUDFLARE_MODEL", "@cf/openai/gpt-oss-20b");
    }
    private String response(String model) {
        return new ObjectMapper().writeValueAsString(java.util.Map.of("model", model, "choices", java.util.List.of(java.util.Map.of("finish_reason", "stop", "message", java.util.Map.of("content", VALID, "reasoning_content", "ignored"))), "usage", java.util.Map.of("prompt_tokens", 10, "completion_tokens", 20, "neurons", 2.5)));
    }
    @Test void cloudflareParsesUsageAndSendsJsonMode() {
        configureCloudflare();
        when(http.post(any(), anyString(), anyString(), anyInt())).thenAnswer(call -> {
            URI uri = call.getArgument(0);
            assertEquals("api.cloudflare.com", uri.getHost());
            String payload = call.getArgument(2);
            assertTrue(payload.contains("json_object"));
            assertFalse(payload.contains("test-token"));
            return new AiHttpClient.Reply(200, response("@cf/openai/gpt-oss-20b"));
        });
        var result = gateway.complete(request);
        assertEquals("cloudflare", result.provider());
        assertEquals(10L, result.usage().inputTokens().longValue());
        assertEquals(2.5, result.usage().neurons().doubleValue());
        assertNull(result.usage().cost());
    }
    @Test void openrouterRequiresExplicitFreeModelAndPrivacyControls() {
        env.setProperty("OPSPILOT_AI_ENABLED", "true");
        env.setProperty("OPSPILOT_AI_PROVIDER", "openrouter");
        assertThrows(AiProviderException.class, () -> gateway.complete(request));
        env.setProperty("OPSPILOT_AI_OPENROUTER_ENABLED", "true");
        env.setProperty("OPSPILOT_AI_OPENROUTER_MODEL", "vendor/model");
        assertThrows(AiProviderException.class, () -> gateway.complete(request));
        env.setProperty("OPSPILOT_AI_OPENROUTER_MODEL", "vendor/model:free");
        env.setProperty("OPENROUTER_API_KEY", "test-token");
        when(http.post(any(), anyString(), anyString(), anyInt())).thenAnswer(call -> {
            URI uri = call.getArgument(0);
            assertEquals("openrouter.ai", uri.getHost());
            var payload = new ObjectMapper().readTree((String) call.getArgument(2));
            assertEquals("deny", payload.path("provider").path("data_collection").asText());
            assertTrue(payload.path("provider").path("require_parameters").asBoolean());
            assertEquals("json_schema", payload.path("response_format").path("type").asText());
            return new AiHttpClient.Reply(200, response("vendor/model:free"));
        });
        assertEquals("openrouter", gateway.complete(request).provider());
    }
    @Test void typedFailuresReleaseGatewayPermit() {
        configureCloudflare();
        for (int status : new int[]{401, 403, 429, 503, 404}) {
            when(http.post(any(), anyString(), anyString(), anyInt())).thenReturn(new AiHttpClient.Reply(status, "secret error body"));
            var failure = assertThrows(AiProviderException.class, () -> gateway.complete(request));
            assertEquals(ChatProvider.status(status), failure.kind());
            assertFalse(failure.getMessage().contains("secret"));
        }
        when(http.post(any(), anyString(), anyString(), anyInt())).thenReturn(new AiHttpClient.Reply(200, "{}"));
        assertEquals(AiProviderException.Kind.INVALID_RESPONSE, assertThrows(AiProviderException.class, () -> gateway.complete(request)).kind());
        env.setProperty("OPSPILOT_AI_TIMEOUT_SECONDS", "999");
        assertEquals(AiProviderException.Kind.CONFIGURATION, assertThrows(AiProviderException.class, () -> gateway.complete(request)).kind());
    }
}
