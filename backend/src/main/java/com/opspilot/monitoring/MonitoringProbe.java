package com.opspilot.monitoring;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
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

    enum Failure { HTTP_STATUS, TIMEOUT, TRANSPORT, UNEXPECTED_CONTENT_TYPE, INVALID_JSON, NOT_READY, BODY_TOO_LARGE }

    record Result(boolean healthy, Integer httpStatus, long latencyMs, Failure failure) {
        Result(boolean healthy, Integer httpStatus, long latencyMs) {
            this(healthy, httpStatus, latencyMs, healthy ? null : httpStatus == null ? Failure.TRANSPORT : Failure.HTTP_STATUS);
        }
    }

    private final ObjectMapper json = new ObjectMapper();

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
        } catch (HttpTimeoutException exception) {
            return new Result(false, null, elapsed(started), Failure.TIMEOUT);
        } catch (IOException exception) {
            return new Result(false, null, elapsed(started), Failure.TRANSPORT);
        }
    }

    private Result readiness(HttpRequest request, long started, MonitoringTarget.Expectation expectation, Duration timeout) throws InterruptedException {
        var pending = client.sendAsync(request, info -> new LimitedBody());
        try {
            var response = pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            int status = response.statusCode();
            if (status < 200 || status >= 300) return new Result(false, status, elapsed(started), Failure.HTTP_STATUS);
            if (!jsonContent(response.headers().firstValue("Content-Type").orElse("")))
                return new Result(false, status, elapsed(started), Failure.UNEXPECTED_CONTENT_TYPE);
            try {
                var body = json.readTree(response.body());
                boolean healthy = expectation == MonitoringTarget.Expectation.UP
                        ? "UP".equals(body.path("status").asText())
                        : "ready".equals(body.path("status").asText()) && "connected".equals(body.path("database").asText());
                return new Result(healthy, status, elapsed(started), healthy ? null : Failure.NOT_READY);
            } catch (RuntimeException exception) {
                return new Result(false, status, elapsed(started), Failure.INVALID_JSON);
            }
        } catch (TimeoutException exception) {
            return new Result(false, null, elapsed(started), Failure.TIMEOUT);
        } catch (ExecutionException exception) {
            return new Result(false, null, elapsed(started), classify(exception));
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
    }

    private static Failure classify(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException) return Failure.TIMEOUT;
            if (cause instanceof BodyTooLargeException) return Failure.BODY_TOO_LARGE;
        }
        return Failure.TRANSPORT;
    }

    private static final class BodyTooLargeException extends IOException {
        BodyTooLargeException() { super("Readiness response too large"); }
    }

    private static boolean jsonContent(String contentType) {
        String media = contentType.split(";", 2)[0].strip().toLowerCase(java.util.Locale.ROOT);
        return media.equals("application/json") || (media.startsWith("application/") && media.endsWith("+json"));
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
                delegate.onError(new BodyTooLargeException());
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
