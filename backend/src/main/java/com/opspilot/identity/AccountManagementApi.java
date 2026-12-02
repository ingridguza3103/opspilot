package com.opspilot.identity;

import com.opspilot.monitoring.MonitoringTarget;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

@RestController
public class AccountManagementApi {
    private final AccountManagement accounts;

    public AccountManagementApi(AccountManagement accounts) { this.accounts = accounts; }

    @PostMapping("/api/v1/account/email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void email(Authentication auth, @Valid @RequestBody EmailChange input,
            HttpServletRequest request, HttpServletResponse response) {
        accounts.changeEmail(auth, input.currentPassword(), input.email());
        logout(auth, request, response);
    }

    @PostMapping("/api/v1/account/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void password(Authentication auth, @Valid @RequestBody PasswordChange input,
            HttpServletRequest request, HttpServletResponse response) {
        accounts.changePassword(auth, input.currentPassword(), input.newPassword());
        logout(auth, request, response);
    }

    @PostMapping("/api/v1/account/delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication auth, @Valid @RequestBody Deletion input,
            HttpServletRequest request, HttpServletResponse response) {
        accounts.delete(auth, input.currentPassword());
        logout(auth, request, response);
    }

    @PutMapping("/api/v1/workspaces/name")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rename(@RequestHeader("X-Workspace-Id") UUID workspace, Principal principal,
            @Valid @RequestBody WorkspaceName input) {
        accounts.renameWorkspace(workspace, principal, input.name());
    }

    @GetMapping("/api/v1/monitoring/targets")
    public List<Target> targets() {
        return Arrays.stream(MonitoringTarget.values()).map(target -> new Target(target.name(), target.endpoint())).toList();
    }

    // Avoid echoing rejected password values in validation error responses.
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public void invalidInput() { }

    private static void logout(Authentication auth, HttpServletRequest request, HttpServletResponse response) {
        new SecurityContextLogoutHandler().logout(request, response, auth);
    }

    public record EmailChange(@NotBlank @Size(max = 72) String currentPassword,
            @NotBlank @Email @Size(max = 254) String email) {
        @Override public String toString() { return "EmailChange[redacted]"; }
    }
    public record PasswordChange(@NotBlank @Size(max = 72) String currentPassword,
            @NotBlank @Size(min = 12, max = 72) String newPassword) {
        @Override public String toString() { return "PasswordChange[redacted]"; }
    }
    public record Deletion(@NotBlank @Size(max = 72) String currentPassword,
            @NotBlank @Pattern(regexp = "DELETE") String confirmation) {
        @Override public String toString() { return "Deletion[redacted]"; }
    }
    public record WorkspaceName(@NotBlank @Size(max = 100) String name) {}
    public record Target(String code, String endpoint) {}
}
