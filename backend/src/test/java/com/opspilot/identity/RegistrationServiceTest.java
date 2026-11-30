package com.opspilot.identity;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

class RegistrationServiceTest {
    private UserAccountRepository users;
    private WorkspaceRepository workspaces;
    private WorkspaceMemberRepository members;
    private PasswordEncoder passwords;
    private RegistrationService service;
    private final RegistrationRequest request = new RegistrationRequest("Demo", "Demo@example.test", "ExamplePassword123!");

    @BeforeEach
    void setUp() {
        users = mock(UserAccountRepository.class);
        workspaces = mock(WorkspaceRepository.class);
        members = mock(WorkspaceMemberRepository.class);
        passwords = mock(PasswordEncoder.class);
        service = new RegistrationService(users, workspaces, members, passwords);
    }

    @Test
    void rejectsLongUtf8Password() {
        var invalid = new RegistrationRequest("demo", "demo@example.test", "é".repeat(37));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.register(invalid)).getStatusCode());
        verifyNoInteractions(users, passwords);
    }

    @Test
    void rejectsDuplicateUsername() {
        when(users.findByUsername("demo")).thenReturn(Optional.of(mock(UserAccount.class)));
        assertConflict();
        verifyNoInteractions(workspaces, members, passwords);
    }

    @Test
    void rejectsDuplicateEmail() {
        when(users.findByEmail("demo@example.test")).thenReturn(Optional.of(mock(UserAccount.class)));
        assertConflict();
        verifyNoInteractions(workspaces, members, passwords);
    }

    @Test
    void rejectsConcurrentDuplicate() {
        when(users.saveAndFlush(any(UserAccount.class))).thenThrow(new DataIntegrityViolationException("duplicate"));
        assertConflict();
        verifyNoInteractions(workspaces, members);
    }

    @Test
    void createsWorkspaceOwner() {
        UUID userId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UserAccount user = mock(UserAccount.class);
        Workspace workspace = mock(Workspace.class);
        when(user.getId()).thenReturn(userId);
        when(workspace.getId()).thenReturn(workspaceId);
        when(users.saveAndFlush(any(UserAccount.class))).thenReturn(user);
        when(workspaces.saveAndFlush(any(Workspace.class))).thenReturn(workspace);
        when(passwords.encode(request.password())).thenReturn("synthetic-hash");
        var result = service.register(request);
        assertEquals(new RegistrationResponse(userId, "demo", "demo@example.test", workspaceId, WorkspaceRole.OWNER), result);
        verify(members).saveAndFlush(argThat(member -> member.getUserId().equals(userId)
                && member.getWorkspaceId().equals(workspaceId) && member.getRole() == WorkspaceRole.OWNER));
        verify(users).saveAndFlush(argThat(account -> "synthetic-hash".equals(account.getPasswordHash())));
        assertFalse(request.toString().contains(request.password()));
    }

    private void assertConflict() {
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.register(request)).getStatusCode());
    }
}
