package com.fabula.api.message;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "message")
@Getter
@Setter
@NoArgsConstructor
public class Message {
    @Id private UUID id = UUID.randomUUID();
    /** Database sequence: strict server-side order (BR-15). */
    @Column(insertable = false, updatable = false)
    @org.hibernate.annotations.Generated
    private Long seq;
    private UUID channelId;
    private UUID authorUserId;
    private UUID clientMessageId;
    /** Kept after deletion for the audit period, but never returned to clients. */
    private String body;
    @Column(name = "is_edited") private boolean edited;
    private Instant createdAt = Instant.now();
    private Instant editedAt;
    private Instant deletedAt;
    private UUID deletedByUserId;
    private Instant pinnedAt;
    private UUID pinnedByUserId;

    public boolean isDeleted() { return deletedAt != null; }
}
