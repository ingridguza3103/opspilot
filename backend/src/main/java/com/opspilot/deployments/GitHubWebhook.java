package com.opspilot.deployments;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/webhooks/github")
class GitHubWebhook {
    private static final int MAX_BYTES = 262_144;
    private final GitHubWebhookService service;

    GitHubWebhook(GitHubWebhookService service) { this.service = service; }

    @PostMapping(value = "/{integrationId}", consumes = "application/json")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void receive(@PathVariable UUID integrationId, @RequestHeader("X-GitHub-Event") String event,
            @RequestHeader("X-GitHub-Delivery") UUID delivery, @RequestHeader("X-Hub-Signature-256") String signature,
            HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MAX_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        byte[] body = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (body.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        service.receive(integrationId, event, delivery, signature, body);
    }
}
