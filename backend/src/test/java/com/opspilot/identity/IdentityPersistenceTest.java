package com.opspilot.identity;

import static org.junit.jupiter.api.Assertions.*;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class IdentityPersistenceTest {
    private final UserAccountRepository users;
    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final EntityManager entityManager;

    @Autowired
    IdentityPersistenceTest(UserAccountRepository users, WorkspaceRepository workspaces,
                            WorkspaceMemberRepository members, EntityManager entityManager) {
        this.users = users;
        this.workspaces = workspaces;
        this.members = members;
        this.entityManager = entityManager;
    }

    private UserAccount createUser() {
        String username = "test-" + UUID.randomUUID();
        return users.saveAndFlush(new UserAccount(username, username + "@example.test",
                "synthetic-test-hash", true, Instant.parse("2026-01-01T00:00:00Z")));
    }

    @Test
    void persistsUserWorkspaceAndMembership() {
        UserAccount user = createUser();
        Instant now = user.getCreatedAt();
        Workspace workspace = workspaces.saveAndFlush(new Workspace("Personal", user.getId(), now));
        WorkspaceMember member = members.saveAndFlush(new WorkspaceMember(
                workspace.getId(), user.getId(), WorkspaceRole.OWNER, now));
        entityManager.clear();

        UserAccount loaded = users.findByUsername(user.getUsername()).orElseThrow();
        assertEquals(user.getId(), loaded.getId());
        assertEquals(user.getEmail(), loaded.getEmail());
        assertEquals(user.getUsername(), loaded.getUsername());
        assertEquals("synthetic-test-hash", loaded.getPasswordHash());
        assertTrue(loaded.getEnabled());
        assertEquals(now, loaded.getCreatedAt());
        assertEquals(user.getId(), users.findByEmail(user.getEmail()).orElseThrow().getId());

        Workspace loadedWorkspace = workspaces.findByCreatedBy(user.getId()).getFirst();
        assertEquals(workspace.getId(), loadedWorkspace.getId());
        assertEquals("Personal", loadedWorkspace.getName());
        assertEquals(user.getId(), loadedWorkspace.getCreatedBy());
        assertEquals(now, loadedWorkspace.getCreatedAt());

        WorkspaceMember loadedMember = members.findByWorkspaceIdAndUserId(workspace.getId(), user.getId()).orElseThrow();
        assertEquals(member.getId(), loadedMember.getId());
        assertEquals(workspace.getId(), loadedMember.getWorkspaceId());
        assertEquals(user.getId(), loadedMember.getUserId());
        assertEquals(WorkspaceRole.OWNER, loadedMember.getRole());
        assertEquals(now, loadedMember.getJoinedAt());
        assertEquals(1, members.findByUserId(user.getId()).size());
        assertTrue(members.findByUserId(UUID.randomUUID()).isEmpty());
    }

    @Test
    void rejectsDuplicateUsername() {
        UserAccount user = createUser();
        assertThrows(DataIntegrityViolationException.class, () -> users.saveAndFlush(
                new UserAccount(user.getUsername(), "other-" + UUID.randomUUID() + "@example.test",
                        "synthetic-test-hash", true, user.getCreatedAt())));
    }

    @Test
    void rejectsDuplicateEmail() {
        UserAccount user = createUser();
        assertThrows(DataIntegrityViolationException.class, () -> users.saveAndFlush(
                new UserAccount("other-" + UUID.randomUUID(), user.getEmail(),
                        "synthetic-test-hash", true, user.getCreatedAt())));
    }

    @Test
    void rejectsDuplicateMembership() {
        UserAccount user = createUser();
        Workspace workspace = workspaces.saveAndFlush(new Workspace("Personal", user.getId(), user.getCreatedAt()));
        members.saveAndFlush(new WorkspaceMember(workspace.getId(), user.getId(), WorkspaceRole.OWNER, user.getCreatedAt()));
        assertThrows(DataIntegrityViolationException.class, () -> members.saveAndFlush(
                new WorkspaceMember(workspace.getId(), user.getId(), WorkspaceRole.MEMBER, user.getCreatedAt())));
    }

    @Test
    void rejectsMembershipForUnknownUser() {
        UserAccount user = createUser();
        Workspace workspace = workspaces.saveAndFlush(new Workspace("Personal", user.getId(), user.getCreatedAt()));
        assertThrows(DataIntegrityViolationException.class, () -> members.saveAndFlush(
                new WorkspaceMember(workspace.getId(), UUID.randomUUID(), WorkspaceRole.VIEWER, user.getCreatedAt())));
    }
}
