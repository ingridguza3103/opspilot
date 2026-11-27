package com.opspilot.identity;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RegistrationService {
    private final UserAccountRepository users;
    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final PasswordEncoder passwords;

    public RegistrationService(UserAccountRepository users, WorkspaceRepository workspaces,
                               WorkspaceMemberRepository members, PasswordEncoder passwords) {
        this.users = users;
        this.workspaces = workspaces;
        this.members = members;
        this.passwords = passwords;
    }

    @Transactional
    public RegistrationResponse register(RegistrationRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password exceeds 72 UTF-8 bytes");
        }
        String username = request.username().toLowerCase(Locale.ROOT);
        String email = request.email().toLowerCase(Locale.ROOT);
        if (users.findByUsername(username).isPresent() || users.findByEmail(email).isPresent()) {
            throw conflict();
        }
        Instant now = Instant.now();
        UserAccount user;
        try {
            user = users.saveAndFlush(new UserAccount(username, email,
                    passwords.encode(request.password()), true, now));
        } catch (DataIntegrityViolationException exception) {
            throw conflict();
        }
        Workspace workspace = workspaces.saveAndFlush(new Workspace("Personal", user.getId(), now));
        members.saveAndFlush(new WorkspaceMember(workspace.getId(), user.getId(), WorkspaceRole.OWNER, now));
        return new RegistrationResponse(user.getId(), username, email, workspace.getId(), WorkspaceRole.OWNER);
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Account already exists");
    }
}
