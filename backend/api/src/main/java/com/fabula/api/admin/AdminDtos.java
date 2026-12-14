package com.fabula.api.admin;

import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditTargetType;
import com.fabula.api.channel.ChannelVisibility;
import com.fabula.api.message.MessageDto;
import com.fabula.api.workspace.MembershipStatus;
import com.fabula.api.workspace.WorkspaceRole;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class AdminDtos {
    private AdminDtos() {}

    // ---------- FR-ADM-03 user directory ----------
    public record DirectoryUser(UUID userId, String displayName, String email, WorkspaceRole role, MembershipStatus status,
            @Schema(description = "When the user joined this workspace") Instant registeredAt, Instant deactivatedAt) {}

    public record DirectoryList(List<DirectoryUser> items) {}

    // ---------- FR-ADM-04 role ----------
    public record ChangeRole(@NotNull WorkspaceRole role) {}

    // ---------- FR-ADM-05 deactivation ----------
    public record UserRef(UUID id, String displayName) {}

    @Schema(description = "A channel where the user is the only active Channel Manager")
    public record ChannelNeedingManager(UUID channelId, String name, ChannelVisibility visibility, List<UserRef> members) {}

    public record DeactivationCheck(
            @Schema(description = "Every channel listed here needs a replacement manager in the deactivate request")
            List<ChannelNeedingManager> channelsNeedingManager) {}

    public record Replacement(@NotNull UUID channelId,
            @NotNull @Schema(description = "An active workspace member; added to the channel if not yet a member") UUID userId) {}

    public record Deactivate(@Valid List<Replacement> replacements) {}

    // ---------- FR-ADM-07 audit log ----------
    public record ChannelRef(UUID id, String name) {}

    public record Target(AuditTargetType type, UUID id, @Schema(description = "Readable name of the target") String label) {}

    public record DeletedMessage(
            @Schema(description = "Original text; null once removed after the audit period") String content,
            UserRef author, UserRef deletedBy, ChannelRef channel, Instant deletedAt,
            @Schema(description = "Every user mentioned in `content`; empty once the content is removed")
            List<MessageDto.Mention> mentions) {}

    public record AuditEntry(UUID id, Instant occurredAt, AuditAction action, UserRef actor, Target target,
            @Schema(description = "User the entry concerns, when any") UserRef targetUser,
            @Schema(type = "object", description = "Extra details recorded with the action") JsonNode details,
            @Schema(description = "Only for MESSAGE_DELETED_BY_MODERATOR") DeletedMessage deletedMessage) {}

    public record AuditPage(List<AuditEntry> items,
            @Schema(description = "Pass as `cursor` for older entries; null on the last page") UUID nextCursor) {}

    // ---------- FR-ADM-08 settings ----------
    public record Settings(int auditRetentionDays,
            @Schema(description = "Maximum channels one user can create; null = no limit") Integer maxChannelsPerUser,
            Instant updatedAt) {}

    public record UpdateSettings(@NotNull @Min(30) @Max(3650) Integer auditRetentionDays,
            @Min(1) @Schema(description = "null removes the limit") Integer maxChannelsPerUser) {}

    // ---------- FR-ADM-09 all channels ----------
    public record OversightChannel(UUID id, String name, String description, ChannelVisibility visibility, int memberCount,
            List<UserRef> managers, boolean isArchived, Instant archivedAt,
            @Schema(description = "Whether the administrator is a member; otherwise the channel opens in ghost mode") boolean isMember) {}

    public record OversightList(List<OversightChannel> items) {}
}
