package com.fabula.api.message;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "message_mention")
@IdClass(MessageMention.Key.class)
@Getter
@Setter
@NoArgsConstructor
public class MessageMention {
    @Id private UUID messageId;
    @Id private UUID mentionedUserId;
    private Instant createdAt = Instant.now();

    public MessageMention(UUID messageId, UUID mentionedUserId) {
        this.messageId = messageId;
        this.mentionedUserId = mentionedUserId;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private UUID messageId;
        private UUID mentionedUserId;
    }
}
