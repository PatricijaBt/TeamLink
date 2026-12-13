package com.fabula.socket;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Presence (FR-MSG-11): OFFLINE without an open connection, AWAY when connected but without API
 * activity for 5 minutes, otherwise ONLINE. Stored in {@code user_presence} for the member list and
 * pushed as presence.changed to everyone connected to the workspace.
 */
@Component
public class PresenceTracker {
    public enum Status { ONLINE, AWAY, OFFLINE }

    public record Key(UUID userId, UUID workspaceId) {}

    public record PresencePayload(UUID userId, Status status) {}

    private final Map<Key, Status> current = new ConcurrentHashMap<>();
    private final Connections connections;
    private final SessionLookup sessions;
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final SocketProperties props;

    public PresenceTracker(Connections connections, SessionLookup sessions, JdbcClient jdbc, ObjectMapper json, SocketProperties props) {
        this.connections = connections;
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.json = json;
        this.props = props;
        // Single replica: after a restart nobody is connected yet.
        jdbc.sql("DELETE FROM user_presence").update();
    }

    public Status status(Key k) {
        return current.getOrDefault(k, Status.OFFLINE);
    }

    public synchronized void refresh(Key k) {
        Status next = Status.OFFLINE;
        if (connections.isConnected(k.userId(), k.workspaceId())) {
            Instant last = sessions.lastActivity(k.userId(), k.workspaceId()).orElse(null);
            next = last != null && last.isAfter(Instant.now().minus(props.awayAfter())) ? Status.ONLINE : Status.AWAY;
        }
        Status prev = status(k);
        if (prev == next) return;
        if (next == Status.OFFLINE) {
            current.remove(k);
            jdbc.sql("DELETE FROM user_presence WHERE workspace_id = ? AND user_id = ?").params(k.workspaceId(), k.userId()).update();
        } else {
            current.put(k, next);
            jdbc.sql("""
                    INSERT INTO user_presence (workspace_id, user_id, status, changed_at) VALUES (?, ?, ?, ?)
                    ON CONFLICT (workspace_id, user_id) DO UPDATE SET status = EXCLUDED.status, changed_at = EXCLUDED.changed_at""")
                    .params(k.workspaceId(), k.userId(), next.name(), Timestamp.from(Instant.now())).update();
        }
        connections.sendToWorkspace(k.workspaceId(),
                json.writeValueAsString(Envelope.of("presence.changed", k.workspaceId(), new PresencePayload(k.userId(), next))));
    }

    /** Re-checks everyone connected or still marked present (activity may have stopped). */
    @Scheduled(fixedDelayString = "${fabula.socket.presence-check-interval:30s}")
    public void refreshAll() {
        Set<Key> keys = new HashSet<>(current.keySet());
        connections.all().forEach(c -> keys.add(new Key(c.principal().userId(), c.principal().workspaceId())));
        keys.forEach(this::refresh);
    }
}
