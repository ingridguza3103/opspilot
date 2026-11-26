
package com.opspilot.api;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;

class StatusControllerTest {

    private final StatusController controller =
            new StatusController();

    @Test
    void shouldReturnCorrectApplicationName() {
        Map<String, String> response = controller.status();

        assertEquals("OpsPilot", response.get("application"));
    }

    @Test
    void shouldReturnUpStatus() {
        Map<String, String> response = controller.status();

        assertEquals("UP", response.get("status"));
    }

    @Test
    void shouldReturnApiVersion() {
        Map<String, String> response = controller.status();

        assertEquals("0.1.0", response.get("version"));
    }

    @Test
    void shouldReturnValidTimestamp() {
        Map<String, String> response = controller.status();

        String timestamp = response.get("timestamp");

        assertNotNull(timestamp);

        assertDoesNotThrow(() -> Instant.parse(timestamp));
    }

    @Test
    void shouldReturnAllRequiredFields() {
        Map<String, String> response = controller.status();

        assertEquals(4, response.size());

        assertTrue(response.containsKey("application"));
        assertTrue(response.containsKey("status"));
        assertTrue(response.containsKey("version"));
        assertTrue(response.containsKey("timestamp"));
    }
}
