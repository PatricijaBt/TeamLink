package com.fabula.socket;

import com.fabula.socket.SessionLookup.Principal;
import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

/** All open WebSocket connections of this (single) Socket Service replica. */
@Component
public class Connections {
    /** Close code sent when the session behind a connection ends (logout, deactivation, password change, expiry). */
    public static final CloseStatus SESSION_ENDED = new CloseStatus(4001, "SESSION_ENDED");

    private static final Logger log = LoggerFactory.getLogger(Connections.class);

    public record Conn(WebSocketSession socket, Principal principal) {}

    private final Map<String, Conn> byId = new ConcurrentHashMap<>();

    public Conn add(WebSocketSession socket, Principal principal) {
        Conn c = new Conn(new ConcurrentWebSocketSessionDecorator(socket, 10_000, 1024 * 1024), principal);
        byId.put(socket.getId(), c);
        return c;
    }

    public Conn remove(WebSocketSession socket) {
        return byId.remove(socket.getId());
    }

    public Collection<Conn> all() {
        return List.copyOf(byId.values());
    }

    public boolean isConnected(UUID userId, UUID workspaceId) {
        return byId.values().stream().anyMatch(c -> c.principal().userId().equals(userId)
                && c.principal().workspaceId().equals(workspaceId));
    }

    /** Sends to every device of the given users in the workspace. */
    public void send(UUID workspaceId, Set<UUID> userIds, String json) {
        for (Conn c : byId.values()) {
            if (c.principal().workspaceId().equals(workspaceId) && userIds.contains(c.principal().userId())) send(c, json);
        }
    }

    /** Sends to everyone connected to the workspace. */
    public void sendToWorkspace(UUID workspaceId, String json) {
        for (Conn c : byId.values()) {
            if (c.principal().workspaceId().equals(workspaceId)) send(c, json);
        }
    }

    public void send(Conn c, String json) {
        try {
            if (c.socket().isOpen()) c.socket().sendMessage(new TextMessage(json));
        } catch (IOException | IllegalStateException e) {
            log.debug("Send failed on {}: {}", c.socket().getId(), e.getMessage());
        }
    }

    /** Closes every connection that belongs to one of the sessions. */
    public void closeSessions(Collection<UUID> sessionIds) {
        for (Conn c : byId.values()) {
            if (sessionIds.contains(c.principal().sessionId())) close(c);
        }
    }

    public void close(Conn c) {
        try {
            c.socket().close(SESSION_ENDED);
        } catch (IOException e) {
            log.debug("Close failed on {}: {}", c.socket().getId(), e.getMessage());
        }
    }
}
