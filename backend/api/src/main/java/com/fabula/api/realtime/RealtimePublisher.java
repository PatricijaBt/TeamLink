package com.fabula.api.realtime;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Bridge from the API to the Socket Service. The API never talks to WebSocket clients itself: it
 * writes each event, with its resolved recipients, to {@code realtime_outbox} and sends
 * {@code NOTIFY fabula_realtime}. Inside a transaction both happen only when it commits.
 */
@Component
public class RealtimePublisher {
    public static final String CHANNEL = "fabula_realtime";

    public record Outgoing(RealtimeEvent event, Audience audience) {}

    /** Internal instruction: close the WebSocket connections of these sessions. */
    public record SessionsRevoked(List<UUID> sessionIds) {}

    private final List<Consumer<Object>> listeners = new CopyOnWriteArrayList<>();
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public RealtimePublisher(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void publish(RealtimeEvent event, Audience audience) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kind", "event");
        out.put("recipientUserIds", recipients(audience));
        out.put("event", event);
        write(out);
        emit(new Outgoing(event, audience));
    }

    public void sessionsRevoked(List<UUID> sessionIds) {
        if (sessionIds.isEmpty()) return;
        write(Map.of("kind", "sessions.revoked", "sessionIds", sessionIds));
        emit(new SessionsRevoked(sessionIds));
    }

    private Set<UUID> recipients(Audience audience) {
        return switch (audience) {
            case Audience.Users u -> new LinkedHashSet<>(u.userIds());
            case Audience.Channel c -> {
                Set<UUID> ids = new LinkedHashSet<>(jdbc.sql("SELECT user_id FROM channel_membership WHERE channel_id = ?")
                        .param(c.channelId()).query(UUID.class).list());
                ids.addAll(c.alsoUserIds());
                yield ids;
            }
        };
    }

    private void write(Object message) {
        Long id = jdbc.sql("INSERT INTO realtime_outbox (payload) VALUES (CAST(? AS jsonb)) RETURNING id")
                .param(json.writeValueAsString(message)).query(Long.class).single();
        jdbc.sql("SELECT pg_notify('" + CHANNEL + "', ?)").param(id.toString()).query(String.class).single();
    }

    /** Registers an in-process listener (used by tests). Returns a handle that removes it. */
    public Runnable subscribe(Consumer<Object> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    private void emit(Object message) {
        for (Consumer<Object> l : listeners) l.accept(message);
    }
}
