package com.fabula.api.channel;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "channel_membership")
@Getter
@Setter
@NoArgsConstructor
public class ChannelMembership {
    @Id private UUID id = UUID.randomUUID();
    private UUID channelId;
    private UUID userId;
    @Enumerated(EnumType.STRING) private ChannelRole role = ChannelRole.MEMBER;
    private Instant joinedAt = Instant.now();
    private UUID lastReadMessageId;
    private Instant lastReadAt;
}
