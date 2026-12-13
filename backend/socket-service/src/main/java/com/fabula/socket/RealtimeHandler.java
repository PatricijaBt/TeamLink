package com.fabula.socket;

import com.fabula.socket.PresenceTracker.Key;
import com.fabula.socket.SessionLookup.Principal;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * One WebSocket connection per device. After connecting, the client automatically receives the
 * events for its channels and its own notifications. Commands go through the HTTPS API; the only
 * client message is the keep-alive {@code {"type":"ping"}}, answered with {@code {"type":"pong"}}.
 */
@Component
public class RealtimeHandler extends TextWebSocketHandler {
    public static final String PRINCIPAL = "fabula.principal";

    private final Connections connections;
    private final PresenceTracker presence;
    private final ObjectMapper json;

    public RealtimeHandler(Connections connections, PresenceTracker presence, ObjectMapper json) {
        this.connections = connections;
        this.presence = presence;
        this.json = json;
    }

    private static Key key(Principal p) {
        return new Key(p.userId(), p.workspaceId());
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Principal p = (Principal) session.getAttributes().get(PRINCIPAL);
        connections.add(session, p);
        presence.refresh(key(p));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        JsonNode msg;
        try {
            msg = json.readTree(message.getPayload());
        } catch (Exception e) {
            return; // ignore anything that is not JSON
        }
        if ("ping".equals(msg.path("type").asString())) {
            connections.all().stream().filter(c -> c.socket().getId().equals(session.getId())).findFirst()
                    .ifPresent(c -> connections.send(c, "{\"type\":\"pong\"}"));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Connections.Conn c = connections.remove(session);
        if (c != null) presence.refresh(key(c.principal()));
    }
}
