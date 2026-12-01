package com.opspilot.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/** Operator-only scrape access; an ordinary workspace session never grants metrics access. */
@Configuration
public class MetricsSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain metricsFilterChain(HttpSecurity http,
            @Value("${opspilot.metrics.token:}") String token) throws Exception {
        return http.securityMatcher("/actuator/prometheus", "/actuator/prometheus/**")
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> auth
                    .requestMatchers(HttpMethod.GET, "/actuator/prometheus")
                    .access((authentication, context) -> new AuthorizationDecision(
                            authorized(context.getRequest().getHeader("Authorization"), token)))
                    .anyRequest().denyAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .build();
    }

    static boolean authorized(String authorization, String token) {
        if (token.length() < 32 || authorization == null || !authorization.startsWith("Bearer ")) return false;
        return MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                authorization.substring(7).getBytes(StandardCharsets.UTF_8));
    }
}
