package com.opspilot.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/** Rejects legacy or revoked sessions, including a login racing with a credential change. */
final class AccountSessionGuard extends OncePerRequestFilter {
    private static final PathPatternRequestMatcher.Builder PATH = PathPatternRequestMatcher.withDefaults();
    private static final RequestMatcher API = PATH.matcher("/api/**");
    private static final RequestMatcher INFO = PATH.matcher("/actuator/info");
    private static final RequestMatcher STATUS = PATH.matcher(HttpMethod.GET, "/api/v1/status");
    private static final RequestMatcher CSRF = PATH.matcher(HttpMethod.GET, "/api/v1/auth/csrf");
    private static final RequestMatcher LOGIN = PATH.matcher(HttpMethod.POST, "/api/v1/auth/login");
    private static final RequestMatcher REGISTER = PATH.matcher(HttpMethod.POST, "/api/v1/auth/register");
    private static final RequestMatcher LOGOUT = PATH.matcher(HttpMethod.POST, "/api/v1/auth/logout");
    private static final RequestMatcher WEBHOOK = PATH.matcher(HttpMethod.POST, "/api/v1/webhooks/github/{integrationId}");
    private final JdbcTemplate jdbc;

    AccountSessionGuard(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !(API.matches(request) || INFO.matches(request)) || STATUS.matches(request) || CSRF.matches(request)
            || LOGIN.matches(request) || REGISTER.matches(request) || LOGOUT.matches(request) || WEBHOOK.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated()) {
            boolean current = auth.getPrincipal() instanceof AccountPrincipal account
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM users WHERE id = ? AND username = ? AND credential_revision = ? AND enabled)
                    """, Boolean.class, account.accountId(), account.getUsername(), account.revision()));
            if (!current) {
                new SecurityContextLogoutHandler().logout(request, response, auth);
                response.setHeader("Cache-Control", "no-store");
                response.setStatus(HttpStatus.UNAUTHORIZED.value());
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
