package com.opspilot.monitoring;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
class MonitoringProbe {
    private final HttpClient client;

    MonitoringProbe(HttpClient client) { this.client = client; }

    record Result(boolean healthy, Integer httpStatus, long latencyMs) {}

    Result check(MonitoringTarget target, Duration timeout) throws InterruptedException {
        long started = System.nanoTime();
        var request = HttpRequest.newBuilder(target.uri()).timeout(timeout)
                .header("User-Agent", "OpsPilot-Monitor/1.0").header("Cache-Control", "no-cache").GET().build();
        if (target.expectation() != MonitoringTarget.Expectation.HTTP) {
            return readiness(request, started, target.expectation(), timeout);
        }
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

    private Result readiness(HttpRequest request, long started, MonitoringTarget.Expectation expectation, Duration timeout) throws InterruptedException {
        var pending = client.sendAsync(request, info -> new LimitedBody());
        try {
            var response = pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            int status = response.statusCode();
            boolean healthy = false;
            if (status >= 200 && status < 300 && response.headers().firstValue("Content-Type")
                    .orElse("").split(";", 2)[0].strip().equalsIgnoreCase("application/json")) {
                try {
                    var body = new ObjectMapper().readTree(response.body());
                    healthy = expectation == MonitoringTarget.Expectation.UP
                            ? "UP".equals(body.path("status").asText())
                            : "ready".equals(body.path("status").asText())
                                && "connected".equals(body.path("database").asText());
                } catch (RuntimeException exception) {
                    // A loading page or invalid JSON is not a successful readiness check.
                    healthy = false;
                }
            }
            return new Result(healthy, status, elapsed(started));
        } catch (ExecutionException | TimeoutException exception) {
            return new Result(false, null, elapsed(started));
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
    }

    /** Keep readiness bodies bounded even when a remote server sends unexpected content. */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;
        @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            delegate.onSubscribe(value);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            bytes += buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            if (bytes > 4096) {
                subscription.cancel();
                delegate.onError(new IOException("Readiness response too large"));
            } else {
                delegate.onNext(buffers);
            }
        }
        @Override public void onError(Throwable error) { delegate.onError(error); }
        @Override public void onComplete() { delegate.onComplete(); }
    }

    private static long elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }
}
