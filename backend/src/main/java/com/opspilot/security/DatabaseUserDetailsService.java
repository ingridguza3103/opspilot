package com.opspilot.security;

import com.opspilot.identity.UserAccountRepository;
import java.util.Locale;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class DatabaseUserDetailsService implements UserDetailsService {
    private final UserAccountRepository users;

    public DatabaseUserDetailsService(UserAccountRepository users) {
        this.users = users;
    }

    @Override
    public UserDetails loadUserByUsername(String identifier) {
        String normalized = identifier.strip().toLowerCase(Locale.ROOT);
        var account = (normalized.contains("@")
            ? users.findByEmail(normalized)
            : users.findByUsername(normalized))
            .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));

        return User.withUsername(account.getUsername())
            .password(account.getPasswordHash())
            .disabled(!account.getEnabled())
            .roles("USER")
            .build();
    }
}
