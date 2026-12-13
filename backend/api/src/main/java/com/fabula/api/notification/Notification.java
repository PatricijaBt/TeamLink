package com.fabula.api.notification;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "notification")
@Getter
@Setter
@NoArgsConstructor
public class Notification {
    @Id private UUID id = UUID.randomUUID();
    private UUID workspaceId;
    private UUID recipientUserId;
    private UUID actorUserId;
    private UUID channelId;
    @Enumerated(EnumType.STRING) private NotificationType type;
    private String text;
    private Instant createdAt = Instant.now();
    private Instant readAt;
}
