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
        assertTrue(probe.check(MonitoringTarget.EXAMPLE).healthy());
        assertFalse(probe.check(MonitoringTarget.EXAMPLE).healthy());
        assertEquals(503, probe.check(MonitoringTarget.EXAMPLE).httpStatus());
        var failure = probe.check(MonitoringTarget.EXAMPLE);
        assertFalse(failure.healthy());
        assertNull(failure.httpStatus());
        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, times(4)).send(requests.capture(), ArgumentMatchers.<HttpResponse.BodyHandler<InputStream>>any());
        assertTrue(requests.getAllValues().stream().allMatch(request -> request.uri().equals(MonitoringTarget.EXAMPLE.uri())));
        assertTrue(MonitoringTarget.matching("https://example.com@127.0.0.1").isEmpty());
    }
}
