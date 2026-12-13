package com.fabula.api.channel;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "channel")
@Getter
@Setter
@NoArgsConstructor
public class Channel {
    @Id private UUID id = UUID.randomUUID();
    private UUID workspaceId;
    private UUID createdByUserId;
    private String name;
    private String description;
    @Enumerated(EnumType.STRING) private ChannelVisibility visibility;
    private Instant createdAt = Instant.now();
    private Instant archivedAt;
    private Instant deletedAt;

    public boolean isArchived() { return archivedAt != null; }
}
