package com.opspilot.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class RegistrationIntegrationTest {
    private final RegistrationService registration;
    private final UserAccountRepository users;
    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final PasswordEncoder passwords;

    @Autowired
    RegistrationIntegrationTest(RegistrationService registration, UserAccountRepository users,
            WorkspaceRepository workspaces, WorkspaceMemberRepository members, PasswordEncoder passwords) {
        this.registration = registration;
        this.users = users;
        this.workspaces = workspaces;
        this.members = members;
        this.passwords = passwords;
    }

    @Test
    void persistsHashedPasswordAndOwnerMembership() {
        String name = "test-" + UUID.randomUUID();
        String password = "ExamplePassword123!";
        var result = registration.register(new RegistrationRequest(name, name + "@example.test", password));
        var user = users.findById(result.userId()).orElseThrow();
        assertNotEquals(password, user.getPasswordHash());
        assertTrue(passwords.matches(password, user.getPasswordHash()));
        assertTrue(user.getEnabled());
        assertEquals(user.getId(), workspaces.findById(result.workspaceId()).orElseThrow().getCreatedBy());
        assertEquals(WorkspaceRole.OWNER, members.findByWorkspaceIdAndUserId(result.workspaceId(), user.getId()).orElseThrow().getRole());
    }
}
