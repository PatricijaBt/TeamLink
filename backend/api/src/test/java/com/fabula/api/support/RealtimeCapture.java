package com.fabula.api.support;

import com.fabula.api.realtime.RealtimePublisher;
import com.fabula.api.realtime.RealtimePublisher.Outgoing;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records what the API publishes to the Socket Service during a test. */
public class RealtimeCapture implements AutoCloseable {
    public final List<Outgoing> events = new CopyOnWriteArrayList<>();
    public final List<UUID> revokedSessions = new CopyOnWriteArrayList<>();
    private final Runnable unsubscribe;

    public RealtimeCapture(RealtimePublisher publisher) {
        unsubscribe = publisher.subscribe(m -> {
            if (m instanceof Outgoing o) events.add(o);
            if (m instanceof RealtimePublisher.SessionsRevoked r) revokedSessions.addAll(r.sessionIds());
        });
    }

    public List<Outgoing> ofType(String type) {
        return events.stream().filter(e -> e.event().type().equals(type)).toList();
    }

    @Override
    public void close() {
        unsubscribe.run();
    }
}
