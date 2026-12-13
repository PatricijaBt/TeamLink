package com.fabula.api.realtime;

import java.util.List;
import java.util.UUID;

/** Who receives an event. */
public sealed interface Audience {
    /** Current channel members, administrators watching it in ghost mode, plus optional extra users. */
    record Channel(UUID channelId, List<UUID> alsoUserIds) implements Audience {
        public Channel(UUID channelId) { this(channelId, List.of()); }
    }

    /** Specific users of the workspace (all their connected devices). */
    record Users(List<UUID> userIds) implements Audience {}
}
