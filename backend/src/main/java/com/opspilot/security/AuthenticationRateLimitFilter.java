package com.opspilot.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bounds expensive public requests across a single application instance. */
final class AuthenticationRateLimitFilter extends OncePerRequestFilter {
    private static final long WINDOW = Duration.ofMinutes(1).toNanos();
    private static final RequestMatcher LOGIN = PathPatternRequestMatcher.withDefaults()
        .matcher(HttpMethod.POST, "/api/v1/auth/login");
    private static final RequestMatcher REGISTER = PathPatternRequestMatcher.withDefaults()
        .matcher(HttpMethod.POST, "/api/v1/auth/register");

    private static final RequestMatcher WEBHOOK = PathPatternRequestMatcher.withDefaults()
        .matcher(HttpMethod.POST, "/api/v1/webhooks/github/{integrationId}");

    private static final RequestMatcher ACCOUNT = PathPatternRequestMatcher.withDefaults()
        .matcher(HttpMethod.POST, "/api/v1/account/{action}");

    private final LongSupplier clock;
    private final SlidingWindow loginLimiter = new SlidingWindow(30);
    private final SlidingWindow accountChanges = new SlidingWindow(12);
    private final SlidingWindow registration = new SlidingWindow(10);
    private final SlidingWindow webhookLimiter = new SlidingWindow(60);

    AuthenticationRateLimitFilter() {
        this(System::nanoTime);
    }

    AuthenticationRateLimitFilter(LongSupplier clock) {
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        SlidingWindow limiter = null;
        if (LOGIN.matches(request)) {
            limiter = loginLimiter;
        } else if (REGISTER.matches(request)) {
            limiter = registration;
        } else if (ACCOUNT.matches(request)) {
            limiter = accountChanges;
        } else if (WEBHOOK.matches(request)) {
            limiter = webhookLimiter;
        }
        long retry = limiter == null ? 0 : limiter.acquire();
        if (retry > 0) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", Long.toString(retry));
            response.setHeader("Cache-Control", "no-store");
            return;
        }
        chain.doFilter(request, response);
    }

    private final class SlidingWindow {
        private final int capacity;
        private final Deque<Long> accepted = new ArrayDeque<>();

        private SlidingWindow(int capacity) {
            this.capacity = capacity;
        }

        private synchronized long acquire() {
            long now = clock.getAsLong();
            while (!accepted.isEmpty() && now - accepted.getFirst() >= WINDOW) {
                accepted.removeFirst();
            }
            if (accepted.size() >= capacity) {
                long remaining = WINDOW - (now - accepted.getFirst());
                return (remaining + 999_999_999L) / 1_000_000_000L;
            }
            accepted.addLast(now);
            return 0;
        }
    }
}
