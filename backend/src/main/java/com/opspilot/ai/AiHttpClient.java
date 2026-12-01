package com.opspilot.ai;

import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

@Component
class AiHttpClient {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    @PreDestroy
    void close() { client.shutdownNow(); }

    record Reply(int status, String body) {}
    Reply post(URI uri, String token, String payload, int seconds) {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(seconds))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
        var pending = client.sendAsync(request, info -> new LimitedBody());
        try {
            var response = pending.get(seconds, TimeUnit.SECONDS);
            return new Reply(response.statusCode(), new String(response.body(), java.nio.charset.StandardCharsets.UTF_8));
        } catch (TimeoutException exception) {
            throw new AiProviderException(AiProviderException.Kind.TIMEOUT);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AiProviderException(AiProviderException.Kind.TRANSPORT);
        } catch (ExecutionException exception) {
            throw new AiProviderException(exception.getCause() instanceof java.net.http.HttpTimeoutException
                    ? AiProviderException.Kind.TIMEOUT : AiProviderException.Kind.TRANSPORT);
        } finally { if (!pending.isDone()) pending.cancel(true); }
    }
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;
        @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        @Override public void onSubscribe(Flow.Subscription value) { subscription = value; delegate.onSubscribe(value); }
        @Override public void onNext(List<ByteBuffer> buffers) {
            bytes += buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            if (bytes > 262144) { subscription.cancel(); delegate.onError(new IllegalStateException("Response too large")); }
            else delegate.onNext(buffers);
        }
        @Override public void onError(Throwable error) { delegate.onError(error); }
        @Override public void onComplete() { delegate.onComplete(); }
    }
}
