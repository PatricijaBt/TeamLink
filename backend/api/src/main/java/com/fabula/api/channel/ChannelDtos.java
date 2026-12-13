package com.fabula.api.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ChannelDtos {
    private ChannelDtos() {}

    public record CreateChannel(
            @NotBlank(message = "Name is required") @Size(max = 80, message = "Name can be at most 80 characters") String name,
            @Size(max = 250, message = "Description can be at most 250 characters") String description,
            @NotNull ChannelVisibility visibility) {}

    @Schema(description = "Only the fields that are sent are changed")
    public record EditChannel(
            @Size(min = 1, max = 80, message = "Name must be 1-80 characters") String name,
            @Size(max = 250, message = "Description can be at most 250 characters") String description) {}

    public record DeleteChannel(@NotNull String confirmName) {}

    public record ChannelDto(
            UUID id,
            String name,
            String description,
            ChannelVisibility visibility,
            UUID createdByUserId,
            Instant createdAt,
            Instant archivedAt,
            boolean isArchived,
            int memberCount,
            @Schema(description = "null when you are not a member") ChannelRole myRole,
            @Schema(description = "true when an administrator views the channel without being a member") boolean isGhost,
            @Schema(description = "Unread messages, not counting your own or deleted ones (FR-NOT-01)") int unreadCount,
            @Schema(description = "Show the channel name in bold") boolean hasUnread,
            @Schema(description = "Browse list only: whether you are a member") Boolean isMember) {}

    public record MyChannels(List<ChannelDto> channels, List<ChannelDto> archivedChannels) {}

    public record ChannelList(List<ChannelDto> items) {}
}
