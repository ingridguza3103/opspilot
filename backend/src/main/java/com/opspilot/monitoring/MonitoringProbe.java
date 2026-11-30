package com.opspilot.monitoring;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.stereotype.Component;

@Component
class MonitoringProbe {
    private final HttpClient client;

    MonitoringProbe(HttpClient client) { this.client = client; }

    record Result(boolean healthy, Integer httpStatus, long latencyMs) {}

    Result check(MonitoringTarget target) throws InterruptedException {
        long started = System.nanoTime();
        var request = HttpRequest.newBuilder(target.uri()).timeout(Duration.ofSeconds(5))
                .header("User-Agent", "OpsPilot-Monitor/1.0").GET().build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            // Measure time to response headers. Never download or retain response bodies.
            long elapsed = elapsed(started);
            response.body().close();
            int status = response.statusCode();
            return new Result(status >= 200 && status < 300, status, elapsed);
        } catch (IOException exception) {
            return new Result(false, null, elapsed(started));
        }
    }

    private static long elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }
}
