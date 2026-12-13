package com.fabula.api.realtime;

import java.util.List;
import java.util.UUID;

/** Who receives an event. Resolved to user ids when the event is published. */
public sealed interface Audience {
    /** Current channel members, plus optional extra users (e.g. a member who was just removed). */
    record Channel(UUID channelId, List<UUID> alsoUserIds) implements Audience {
        public Channel(UUID channelId) { this(channelId, List.of()); }
    }

    /** Specific users of the workspace (all their connected devices). */
    record Users(List<UUID> userIds) implements Audience {}
}
