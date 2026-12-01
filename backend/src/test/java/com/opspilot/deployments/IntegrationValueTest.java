package com.opspilot.deployments;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class IntegrationValueTest {
    @Test
    void comparesCiphertextByContentWithoutLoggingIt() {
        UUID workspace = UUID.randomUUID();
        UUID service = UUID.randomUUID();
        var first = new GitHubWebhookService.Integration(workspace, service, "Example", "owner/repo", new byte[]{11, 22, 33});
        var same = new GitHubWebhookService.Integration(workspace, service, "Example", "owner/repo", new byte[]{11, 22, 33});
        first.encrypted()[0] = 99;
        assertEquals(first, same);
        assertEquals(first.hashCode(), same.hashCode());
        assertNotEquals(first, new GitHubWebhookService.Integration(workspace, service, "Example", "owner/repo", new byte[]{11, 22, 34}));
        assertNotEquals(first, new GitHubWebhookService.Integration(UUID.randomUUID(), service, "Example", "owner/repo", new byte[]{11, 22, 33}));
        assertNotEquals(first, new GitHubWebhookService.Integration(workspace, UUID.randomUUID(), "Example", "owner/repo", new byte[]{11, 22, 33}));
        assertNotEquals(first, new GitHubWebhookService.Integration(workspace, service, "Other", "owner/repo", new byte[]{11, 22, 33}));
        assertNotEquals(first, new GitHubWebhookService.Integration(workspace, service, "Example", "owner/other", new byte[]{11, 22, 33}));
        assertNotEquals(null, first);
        assertTrue(first.toString().contains("encrypted=[REDACTED]"));
        assertFalse(first.toString().contains("11, 22, 33"));
    }
}
