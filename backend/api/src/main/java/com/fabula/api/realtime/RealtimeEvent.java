package com.fabula.api.realtime;

import java.time.Instant;
import java.util.UUID;

/**
 * Event envelope delivered to clients over WebSocket (system description 4.5.3).
 * The payload never contains the text of deleted messages.
 */
public record RealtimeEvent(UUID eventId, String type, Instant occurredAt, UUID workspaceId, UUID channelId, Object payload) {
    public static RealtimeEvent of(String type, UUID workspaceId, UUID channelId, Object payload) {
        return new RealtimeEvent(UUID.randomUUID(), type, Instant.now(), workspaceId, channelId, payload);
    }
}
