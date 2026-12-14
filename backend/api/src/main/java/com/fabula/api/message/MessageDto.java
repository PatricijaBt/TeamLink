package com.fabula.api.message;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MessageDto(
        UUID id,
        UUID channelId,
        UUID clientMessageId,
        Author author,
        @Schema(description = "null when the message is deleted: show the \"message deleted\" placeholder") String body,
        boolean isDeleted,
        boolean isEdited,
        Instant editedAt,
        Instant createdAt,
        Instant deletedAt,
        Instant pinnedAt,
        UUID pinnedByUserId,
        List<UUID> mentionedUserIds,
        @Schema(description = "Every mentioned user, to show <@userId> tokens as names; empty when the message is deleted")
        List<Mention> mentions) {

    public record Author(UUID id, String displayName,
            @Schema(description = "Show \"(deactivated)\" after the name") boolean deactivated) {}

    public record Mention(UUID id, String displayName,
            @Schema(description = "Show \"(deactivated)\" after the name") boolean deactivated) {}
}
