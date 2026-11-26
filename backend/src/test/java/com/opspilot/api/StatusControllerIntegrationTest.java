
package com.opspilot.api;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class StatusControllerIntegrationTest {

    private final Environment environment;

    @Autowired
    StatusControllerIntegrationTest(Environment environment) {
        this.environment = environment;
    }

    @Test
    void shouldExposeStatusEndpoint() throws Exception {
        String port = environment.getRequiredProperty(
                "local.server.port"
        );

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(
                    "http://localhost:" + port + "/api/v1/status"
                ))
                .GET()
                .build();

        HttpResponse<String> response = HttpClient.newHttpClient()
                .send(
                    request,
                    HttpResponse.BodyHandlers.ofString()
                );

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("OpsPilot"));
        assertTrue(response.body().contains("\"UP\""));
    }
}
