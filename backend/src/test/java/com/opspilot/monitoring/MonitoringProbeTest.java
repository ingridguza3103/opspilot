package com.opspilot.monitoring;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpHeaders;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.concurrent.Flow;
import java.util.Map;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

class MonitoringProbeTest {
    @Test
    @SuppressWarnings("unchecked")
    void usesFixedDestinationAndClassifiesResponses() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.body()).thenReturn(new ByteArrayInputStream(new byte[0]));
        when(response.statusCode()).thenReturn(200, 302, 503);
        when(client.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<InputStream>>any()))
                .thenReturn(response, response, response).thenThrow(new IOException("unavailable"));
        var probe = new MonitoringProbe(client);
        assertTrue(probe.check(MonitoringTarget.EXAMPLE, Duration.ofSeconds(10)).healthy());
        assertFalse(probe.check(MonitoringTarget.EXAMPLE, Duration.ofSeconds(10)).healthy());
        assertEquals(503, probe.check(MonitoringTarget.EXAMPLE, Duration.ofSeconds(10)).httpStatus());
        var failure = probe.check(MonitoringTarget.EXAMPLE, Duration.ofSeconds(10));
        assertFalse(failure.healthy());
        assertNull(failure.httpStatus());
        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, times(4)).send(requests.capture(), ArgumentMatchers.<HttpResponse.BodyHandler<InputStream>>any());
        assertTrue(requests.getAllValues().stream().allMatch(request -> request.uri().equals(MonitoringTarget.EXAMPLE.uri())));
        assertTrue(MonitoringTarget.matching("https://example.com@127.0.0.1").isEmpty());
    }
    @Test
    @SuppressWarnings("unchecked")
    void validatesReadinessContentInsteadOfAcceptingLoadingPages() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of("Content-Type", List.of("text/html")), (a, b) -> true),
                HttpHeaders.of(Map.of("Content-Type", List.of("application/json")), (a, b) -> true),
                HttpHeaders.of(Map.of("Content-Type", List.of("application/json")), (a, b) -> true),
                HttpHeaders.of(Map.of("Content-Type", List.of("application/vnd.spring-boot.actuator.v3+json")), (a, b) -> true));
        when(response.body()).thenReturn("{\"status\":\"ready\",\"database\":\"disconnected\"}".getBytes(StandardCharsets.UTF_8),
                "{\"status\":\"ready\",\"database\":\"connected\"}".getBytes(StandardCharsets.UTF_8),
                "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8));
        when(client.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(CompletableFuture.completedFuture(response));
        var probe = new MonitoringProbe(client);
        assertEquals(MonitoringProbe.Failure.UNEXPECTED_CONTENT_TYPE, probe.check(MonitoringTarget.BUDGET, Duration.ofSeconds(10)).failure());
        assertEquals(MonitoringProbe.Failure.NOT_READY, probe.check(MonitoringTarget.CALORIE, Duration.ofSeconds(10)).failure());
        assertTrue(probe.check(MonitoringTarget.CALORIE, Duration.ofSeconds(10)).healthy());
        assertTrue(probe.check(MonitoringTarget.OPSPILOT, Duration.ofSeconds(10)).healthy());
    }
    @Test
    @SuppressWarnings("unchecked")
    void rejectsOversizedReadinessBodies() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Flow.Subscription subscription = mock(Flow.Subscription.class);
        when(client.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenAnswer(invocation -> {
                    HttpResponse.BodyHandler<byte[]> handler = invocation.getArgument(1);
                    var subscriber = handler.apply(mock(HttpResponse.ResponseInfo.class));
                    subscriber.onSubscribe(subscription);
                    subscriber.onNext(List.of(ByteBuffer.allocate(4097)));
                    return subscriber.getBody().thenApply(bytes -> {
                        HttpResponse<byte[]> response = mock(HttpResponse.class);
                        return response;
                    }).toCompletableFuture();
                });
        var probe = new MonitoringProbe(client);
        assertEquals(MonitoringProbe.Failure.BODY_TOO_LARGE, probe.check(MonitoringTarget.BUDGET, Duration.ofSeconds(10)).failure());
        verify(subscription).cancel();
    }
}
