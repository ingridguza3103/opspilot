package com.opspilot.identity;

import com.opspilot.security.AccountPrincipal;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class AccountController {
    private final UserAccountRepository users;
    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;

    public AccountController(UserAccountRepository users,
            WorkspaceRepository workspaces, WorkspaceMemberRepository members) {
        this.users = users;
        this.workspaces = workspaces;
        this.members = members;
    }

    @GetMapping("/api/v1/auth/me")
    @Transactional(readOnly = true)
    public AccountResponse me(Principal principal) {
        var account = activeAccount(principal);
        return new AccountResponse(account.getId(), account.getUsername(), account.getEmail());
    }

    @GetMapping("/api/v1/workspaces")
    @Transactional(readOnly = true)
    public List<WorkspaceResponse> workspaces(Principal principal) {
        var account = activeAccount(principal);
        return members.findByUserId(account.getId()).stream()
            .map(member -> new WorkspaceResponse(member.getWorkspaceId(),
                workspaces.findById(member.getWorkspaceId()).orElseThrow().getName(),
                member.getRole()))
            .toList();
    }

    private UserAccount activeAccount(Principal principal) {
        var identity = AccountPrincipal.require(principal);
        return users.findById(identity.accountId())
            .filter(account -> account.getEnabled() && account.getCredentialRevision() == identity.revision())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    public record AccountResponse(UUID userId, String username, String email) {}
    public record WorkspaceResponse(UUID workspaceId, String name, WorkspaceRole role) {}
}
