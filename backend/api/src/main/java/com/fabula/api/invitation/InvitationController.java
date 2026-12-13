package com.fabula.api.invitation;

import com.fabula.api.auth.AuthDtos.SessionResponse;
import com.fabula.api.auth.ClientType;
import com.fabula.api.auth.CurrentUser;
import com.fabula.api.auth.Permission;
import com.fabula.api.invitation.InvitationService.InvitationCreated;
import com.fabula.api.invitation.InvitationService.InvitationInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@Tag(name = "Invitations")
public class InvitationController {
    private final InvitationService invitations;

    public InvitationController(InvitationService invitations) {
        this.invitations = invitations;
    }

    public record CreateInvitation(@NotBlank @Email @Size(max = 320) String email) {}

    public record AcceptInvitation(@Size(max = 100) String displayName, @NotBlank String password, ClientType clientType) {}

    @PostMapping("/api/v1/workspaces/{workspaceId}/admin/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Invite a person by email (administrator, web only) (FR-ADM-01, FR-ADM-11)",
            description = "Creates a single-use link valid for 7 days and emails it. `inviteUrl` is returned so it can "
                    + "also be copied. The token is shown only in this response.")
    public InvitationCreated create(@PathVariable UUID workspaceId, @Valid @RequestBody CreateInvitation req) {
        var ctx = CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_MANAGE_INVITATIONS);
        return invitations.create(ctx.workspaceId(), ctx.userId(), req.email());
    }

    @GetMapping("/api/v1/invitations/{token}")
    @Operation(summary = "Check an invitation link before registering",
            description = "`accountExists` tells the page whether to show a registration form or a password-only form.")
    public InvitationInfo inspect(@PathVariable String token) {
        return invitations.inspect(token);
    }

    @PostMapping("/api/v1/invitations/{token}/accept")
    @Operation(summary = "Register through an invitation, or join with an existing account (FR-AUTH-01)",
            description = "New person: send displayName and password. Existing account: send only password. "
                    + "Returns a session in the inviting workspace.")
    public SessionResponse accept(@PathVariable String token, @Valid @RequestBody AcceptInvitation req) {
        return invitations.accept(token, req.displayName(), req.password(), req.clientType());
    }
}
