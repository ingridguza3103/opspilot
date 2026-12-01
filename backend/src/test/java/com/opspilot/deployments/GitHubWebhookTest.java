package com.opspilot.deployments;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

class GitHubWebhookTest {
    @Test
    void boundsIncomingBodiesBeforeDelegating() throws Exception {
        var service = mock(GitHubWebhookService.class);
        var webhook = new GitHubWebhook(service);
        var request = new MockHttpServletRequest();
        byte[] payload = {1, 2};
        request.setContent(payload);
        UUID integration = UUID.randomUUID();
        UUID delivery = UUID.randomUUID();
        webhook.receive(integration, "ping", delivery, "signature", request);
        verify(service).receive(integration, "ping", delivery, "signature", payload);
        var oversized = new MockHttpServletRequest();
        oversized.setContent(new byte[262145]);
        assertEquals(413, assertThrows(ResponseStatusException.class,
                () -> webhook.receive(integration, "ping", delivery, "signature", oversized)).getStatusCode().value());
        verifyNoMoreInteractions(service);
    }
}
