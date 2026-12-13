package com.fabula.api.notification;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

public record NotificationDto(
        UUID id,
        NotificationType type,
        String text,
        @Schema(description = "Link to this channel when present") UUID channelId,
        UUID actorUserId,
        Instant createdAt,
        Instant readAt) {

    public static NotificationDto of(Notification n) {
        return new NotificationDto(n.getId(), n.getType(), n.getText(), n.getChannelId(), n.getActorUserId(),
                n.getCreatedAt(), n.getReadAt());
    }
}
