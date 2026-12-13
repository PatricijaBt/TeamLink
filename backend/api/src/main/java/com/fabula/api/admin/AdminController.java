package com.fabula.api.admin;

import com.fabula.api.admin.AdminDtos.*;
import com.fabula.api.audit.AuditAction;
import com.fabula.api.auth.AuthContext;
import com.fabula.api.auth.CurrentUser;
import com.fabula.api.auth.Permission;
import com.fabula.api.workspace.MembershipStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** Workspace Administrator functions (FR-ADM-03 to FR-ADM-05, FR-ADM-07 to FR-ADM-09). */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/admin")
@Tag(name = "Administration")
public class AdminController {
    private final AdminUserService users;
    private final AuditLogService auditLog;
    private final AdminWorkspaceService workspace;

    public AdminController(AdminUserService users, AuditLogService auditLog, AdminWorkspaceService workspace) {
        this.users = users;
        this.auditLog = auditLog;
        this.workspace = workspace;
    }

    // ---------- FR-ADM-03 ----------
    @GetMapping("/users")
    @Operation(summary = "User directory (web only)", description = "Search by name or email (q) and filter by status.")
    public DirectoryList directory(@PathVariable UUID workspaceId, @RequestParam(required = false) String q,
            @RequestParam(required = false) MembershipStatus status) {
        return users.directory(CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_VIEW_MEMBERS), q, status);
    }

    @GetMapping("/users/{userId}/events")
    @Operation(summary = "Key events of a user: audit entries concerning them, 50 per page, newest first (web only)")
    public AuditPage userEvents(@PathVariable UUID workspaceId, @PathVariable UUID userId,
            @RequestParam(required = false) UUID cursor) {
        AuthContext ctx = CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_VIEW_MEMBERS);
        return auditLog.page(ctx.workspaceId(), new AuditLogService.Filter(null, null, null, null, userId), cursor);
    }

    // ---------- FR-ADM-04 ----------
    @PatchMapping("/users/{userId}/role")
    @Operation(summary = "Change a user's workspace role (web only)",
            description = "The last active administrator cannot be demoted (BR-17). The user is notified; new rights apply at once.")
    public DirectoryUser changeRole(@PathVariable UUID workspaceId, @PathVariable UUID userId, @Valid @RequestBody ChangeRole req) {
        return users.changeRole(CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_MANAGE_ROLES), userId, req.role());
    }

    // ---------- FR-ADM-05 ----------
    @GetMapping("/users/{userId}/deactivation-check")
    @Operation(summary = "Channels that need a replacement Channel Manager before this user can be deactivated (web only)")
    public DeactivationCheck deactivationCheck(@PathVariable UUID workspaceId, @PathVariable UUID userId) {
        return users.deactivationCheck(CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_REMOVE_MEMBERS), userId);
    }

    @PostMapping("/users/{userId}/deactivate")
    @Operation(summary = "Deactivate a user (web only)",
            description = "Give a replacement manager for every channel from deactivation-check, otherwise 409 "
                    + "REPLACEMENT_MANAGER_REQUIRED. The user's sessions in this workspace end immediately.")
    public DirectoryUser deactivate(@PathVariable UUID workspaceId, @PathVariable UUID userId,
            @Valid @RequestBody(required = false) Deactivate req) {
        return users.deactivate(CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_REMOVE_MEMBERS), userId,
                req == null ? null : req.replacements());
    }

    @PostMapping("/users/{userId}/reactivate")
    @Operation(summary = "Reactivate a user (web only)", description = "Channel memberships are restored.")
    public DirectoryUser reactivate(@PathVariable UUID workspaceId, @PathVariable UUID userId) {
        return users.reactivate(CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_REMOVE_MEMBERS), userId);
    }

    // ---------- FR-ADM-07 ----------
    @GetMapping("/audit-log")
    @Operation(summary = "Audit log, 50 entries per page, newest first",
            description = "Filters: from/to (ISO-8601 instants, to is exclusive), actorUserId, action. Message deletion "
                    + "entries include the original content, author, deleter, channel and time.")
    public AuditPage auditLog(@PathVariable UUID workspaceId, @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to, @RequestParam(required = false) UUID actorUserId,
            @RequestParam(required = false) AuditAction action, @RequestParam(required = false) UUID cursor) {
        AuthContext ctx = CurrentUser.require(Permission.ORGANIZATION_VIEW_AUDIT_LOG);
        return auditLog.page(ctx.workspaceId(), new AuditLogService.Filter(from, to, actorUserId, action, null), cursor);
    }

    // ---------- FR-ADM-08 ----------
    @GetMapping("/settings")
    @Operation(summary = "Workspace settings (web only)")
    public Settings settings(@PathVariable UUID workspaceId) {
        return workspace.get(CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_MANAGE_SETTINGS));
    }

    @PutMapping("/settings")
    @Operation(summary = "Update workspace settings (web only)",
            description = "auditRetentionDays 30–3650; maxChannelsPerUser null for no limit. Changes are audited.")
    public Settings updateSettings(@PathVariable UUID workspaceId, @Valid @RequestBody UpdateSettings req) {
        return workspace.update(CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_MANAGE_SETTINGS), req);
    }

    // ---------- FR-ADM-09 ----------
    @GetMapping("/channels")
    @Operation(summary = "All channels, including private ones (web only)",
            description = "Open any channel with the normal channel and message endpoints; when not a member it is ghost mode.")
    public OversightList allChannels(@PathVariable UUID workspaceId) {
        return workspace.allChannels(CurrentUser.requireAdminOnWeb(Permission.ORGANIZATION_OVERSEE_CHANNELS));
    }
}
