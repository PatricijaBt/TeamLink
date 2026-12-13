package com.fabula.api.message;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "message_revision")
@Getter
@Setter
@NoArgsConstructor
public class MessageRevision {
    @Id private UUID id = UUID.randomUUID();
    private UUID messageId;
    private String body;
    private Instant validUntil;
    private Instant replacedAt = Instant.now();
}
