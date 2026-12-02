package com.opspilot.security;

import com.opspilot.identity.UserAccount;
import java.io.Serial;
import java.security.Principal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.server.ResponseStatusException;

/** Serialized server-side session identity. The authentication provider erases the password hash. */
public final class AccountPrincipal implements UserDetails, CredentialsContainer {
    @Serial private static final long serialVersionUID = 1L;
    private static final List<GrantedAuthority> AUTHORITIES = List.of(new SimpleGrantedAuthority("ROLE_USER"));
    private final UUID accountId;
    private final String username;
    private final long revision;
    private final boolean enabled;
    private String password;

    AccountPrincipal(UserAccount account) {
        accountId = account.getId();
        username = account.getUsername();
        revision = account.getCredentialRevision();
        enabled = account.getEnabled();
        password = account.getPasswordHash();
    }

    public UUID accountId() { return accountId; }
    public long revision() { return revision; }
    @Override public String getUsername() { return username; }
    @Override public String getPassword() { return password; }
    @Override public boolean isEnabled() { return enabled; }
    @Override public boolean isAccountNonExpired() { return true; }
    @Override public boolean isAccountNonLocked() { return true; }
    @Override public boolean isCredentialsNonExpired() { return true; }
    @Override public Collection<? extends GrantedAuthority> getAuthorities() { return AUTHORITIES; }
    @Override public void eraseCredentials() { password = null; }
    @Override public String toString() { return "AccountPrincipal[redacted]"; }

    public static AccountPrincipal require(Principal principal) {
        if (principal instanceof Authentication auth && auth.isAuthenticated()
                && auth.getPrincipal() instanceof AccountPrincipal account) return account;
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
}
