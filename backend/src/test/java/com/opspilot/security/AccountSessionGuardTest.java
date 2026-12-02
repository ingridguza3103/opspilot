package com.opspilot.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;

import com.opspilot.identity.UserAccount;

import jakarta.servlet.http.HttpServletResponse;

class AccountSessionGuardTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AccountSessionGuard guard = new AccountSessionGuard(jdbc);

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test
    void acceptsMatchingPrincipalAndErasesCredentials() throws Exception {
        var account = mock(UserAccount.class);
        var id = UUID.randomUUID();
        when(account.getId()).thenReturn(id);
        when(account.getUsername()).thenReturn("test-user");
        var syntheticHash = UUID.randomUUID().toString();
        when(account.getPasswordHash()).thenReturn(syntheticHash);
        when(account.getEnabled()).thenReturn(true);
        when(account.getCredentialRevision()).thenReturn(2L);
        var principal = new AccountPrincipal(account);
        assertEquals(syntheticHash, principal.getPassword());
        principal.eraseCredentials();
        assertNull(principal.getPassword());
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(id), eq("test-user"), eq(2L))).thenReturn(true);
        assertEquals(204, request("/api/v1/auth/me").getStatus());
        assertEquals(id, AccountPrincipal.require(auth).accountId());
        assertTrue(principal.isEnabled());
        assertTrue(principal.isAccountNonExpired());
        assertTrue(principal.isAccountNonLocked());
        assertTrue(principal.isCredentialsNonExpired());
        assertEquals("AccountPrincipal[redacted]", principal.toString());
    }

    @Test
    void rejectsStaleCredentialRevision() throws Exception {
        var account = mock(UserAccount.class);
        var id = UUID.randomUUID();
        when(account.getId()).thenReturn(id);
        when(account.getUsername()).thenReturn("test-user");
        when(account.getEnabled()).thenReturn(true);
        var principal = new AccountPrincipal(account);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(id), eq("test-user"), eq(0L))).thenReturn(false);
        assertEquals(401, request("/api/v1/auth/me").getStatus());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void rejectsLegacyPrincipalButLeavesPublicStatusAccessible() throws Exception {
        var legacy = User.withUsername("legacy").password(UUID.randomUUID().toString()).roles("USER").build();
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(legacy, null, legacy.getAuthorities()));
        assertEquals(204, request("/api/v1/status").getStatus());
        assertEquals(401, request("/api/v1/auth/me").getStatus());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(jdbc);
    }

    @Test
    void leavesUnauthenticatedRequestForSecurityChain() throws Exception {
        assertEquals(204, request("/api/v1/auth/me").getStatus());
        verifyNoInteractions(jdbc);
    }

    private MockHttpServletResponse request(String path) throws Exception {
        var request = new MockHttpServletRequest("GET", path);
        var response = new MockHttpServletResponse();
        guard.doFilter(request, response, (req, res) -> ((HttpServletResponse) res).setStatus(204));
        return response;
    }
}
