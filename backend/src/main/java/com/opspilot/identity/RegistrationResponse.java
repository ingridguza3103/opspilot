package com.opspilot.identity;

import java.util.UUID;

public record RegistrationResponse(UUID userId, String username, String email,
                                   UUID workspaceId, WorkspaceRole role) {}
