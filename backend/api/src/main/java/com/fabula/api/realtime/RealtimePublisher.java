package com.fabula.api.realtime;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * Bridge from the API to the Socket Service. The API never talks to WebSocket clients itself:
 * it publishes here and the Socket Service delivers.
 */
@Component
public class RealtimePublisher {
    public record Outgoing(RealtimeEvent event, Audience audience) {}

    /** Internal instruction: close the WebSocket connections of these sessions. */
    public record SessionsRevoked(List<UUID> sessionIds) {}

    private final List<Consumer<Object>> listeners = new CopyOnWriteArrayList<>();

    public void publish(RealtimeEvent event, Audience audience) {
        emit(new Outgoing(event, audience));
    }

    public void sessionsRevoked(List<UUID> sessionIds) {
        if (!sessionIds.isEmpty()) emit(new SessionsRevoked(sessionIds));
    }

    /** Registers a listener (the Socket Service bridge, or tests). Returns a handle that removes it. */
    public Runnable subscribe(Consumer<Object> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    private void emit(Object message) {
        for (Consumer<Object> l : listeners) l.accept(message);
    }
}
