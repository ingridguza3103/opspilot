package com.opspilot.monitoring;

import java.net.URI;
import java.util.Arrays;
import java.util.Optional;

/** Operator-owned, exact endpoints. Registry values are never used as request destinations. */
enum MonitoringTarget {
    OPSPILOT("https://p01--opspilot--czph5fkhvykv.code.run/actuator/health"),
    GITHUB("https://api.github.com"),
    EXAMPLE("https://example.com");

    private final String endpoint;
    private final URI uri;

    MonitoringTarget(String endpoint) {
        this.endpoint = endpoint;
        this.uri = URI.create(endpoint);
    }

    String endpoint() { return endpoint; }
    URI uri() { return uri; }

    static Optional<MonitoringTarget> matching(String endpoint) {
        return Arrays.stream(values()).filter(target -> target.endpoint.equals(endpoint)).findFirst();
    }
}
