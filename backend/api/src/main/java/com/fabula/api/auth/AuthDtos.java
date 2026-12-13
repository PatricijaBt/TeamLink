package com.fabula.api.auth;

import com.fabula.api.common.StrongPassword;
import com.fabula.api.workspace.WorkspaceRole;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request and response bodies of the authentication endpoints. */
public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterWorkspaceRequest(
            @NotBlank @Size(max = 150) String workspaceName,
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 100) String displayName,
            @NotNull @StrongPassword String password,
            ClientType clientType) {}

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password,
            ClientType clientType,
            @Schema(description = "Optional: log straight into this workspace") UUID workspaceId) {}

    public record SelectWorkspaceRequest(@NotBlank String loginTicket, @NotNull UUID workspaceId) {}

    public record UserSummary(UUID id, String email, String displayName) {}

    public record WorkspaceSummary(UUID id, String name, WorkspaceRole role) {}

    @Schema(description = "Returned whenever a session is issued")
    public record SessionResponse(
            @Schema(description = "Bearer token. Send it as `Authorization: Bearer <token>`.") String token,
            @Schema(description = "Slides forward to 12 h after the last request") Instant expiresAt,
            UserSummary user,
            WorkspaceSummary workspace) {}

    public enum LoginStatus { AUTHENTICATED, WORKSPACE_SELECTION_REQUIRED }

    @Schema(description = "AUTHENTICATED: `session` is set. WORKSPACE_SELECTION_REQUIRED: `loginTicket` and `workspaces` are set.")
    public record LoginResponse(
            LoginStatus status,
            SessionResponse session,
            @Schema(description = "Valid for 5 minutes; pass to POST /auth/select-workspace") String loginTicket,
            List<WorkspaceSummary> workspaces) {}

    public record CurrentSession(UUID sessionId, UserSummary user, WorkspaceSummary workspace, ClientType clientType) {}
}
