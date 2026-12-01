package com.opspilot.monitoring;

import java.net.URI;
import java.util.Arrays;
import java.util.Optional;

/** Operator-owned, exact endpoints. Registry values are never used as request destinations. */
public enum MonitoringTarget {
    OPSPILOT("https://p01--opspilot--czph5fkhvykv.code.run/actuator/health", Expectation.UP),
    GITHUB("https://api.github.com", Expectation.HTTP),
    EXAMPLE("https://example.com", Expectation.HTTP),
    BUDGET("https://budget-assistant-p1y3.onrender.com/api/ready", Expectation.READY),
    CALORIE("https://calorie-tracker-e6b4.onrender.com/api/ready", Expectation.READY);

    enum Expectation { HTTP, UP, READY }

    private final Expectation expectation;
    private final String endpoint;
    private final URI uri;

    MonitoringTarget(String endpoint, Expectation expectation) {
        this.expectation = expectation;
        this.endpoint = endpoint;
        this.uri = URI.create(endpoint);
    }

    public String endpoint() { return endpoint; }
    URI uri() { return uri; }
    Expectation expectation() { return expectation; }

    public static Optional<MonitoringTarget> matching(String endpoint) {
        return Arrays.stream(values()).filter(target -> target.endpoint.equals(endpoint)).findFirst();
    }
}
