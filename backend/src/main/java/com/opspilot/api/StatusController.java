package com.opspilot.api;

import java.time.Instant;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class StatusController {

    @GetMapping("/status")
    public Map<String, String> status() {
        return Map.of(
            "application", "OpsPilot",
            "status", "UP",
            "version", "0.1.1",
            "timestamp", Instant.now().toString()
        );
    }
}
