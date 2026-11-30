package com.opspilot.identity;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.csrf.DefaultCsrfToken;

class RegistrationControllerTest {
    @Test
    void delegatesRegistration() {
        var service = mock(RegistrationService.class);
        var request = new RegistrationRequest("demo", "demo@example.test", "ExamplePassword123!");
        var response = new RegistrationResponse(UUID.randomUUID(), request.username(), request.email(), UUID.randomUUID(), WorkspaceRole.OWNER);
        when(service.register(request)).thenReturn(response);
        assertEquals(response, new RegistrationController(service).register(request));
    }

    @Test
    void returnsCsrfTokenAndHeader() {
        var controller = new RegistrationController(mock(RegistrationService.class));
        assertEquals(new RegistrationController.CsrfResponse("X-CSRF-TOKEN", "synthetic-token"),
                controller.csrf(new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "synthetic-token")));
    }
}
