package com.fabula.socket;

import java.time.Instant;
import java.util.UUID;

/** The event envelope shared with the API (system description 4.5.3). */
public record Envelope(UUID eventId, String type, Instant occurredAt, UUID workspaceId, UUID channelId, Object payload) {
    public static Envelope of(String type, UUID workspaceId, Object payload) {
        return new Envelope(UUID.randomUUID(), type, Instant.now(), workspaceId, null, payload);
    }
}
