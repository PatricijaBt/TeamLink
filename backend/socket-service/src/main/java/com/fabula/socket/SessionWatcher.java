package com.fabula.socket;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Safety net next to the sessions.revoked messages from the API: closes connections whose session
 * expired, was revoked or whose workspace membership is no longer active.
 */
@Component
public class SessionWatcher {
    private final Connections connections;
    private final SessionLookup sessions;

    public SessionWatcher(Connections connections, SessionLookup sessions) {
        this.connections = connections;
        this.sessions = sessions;
    }

    @Scheduled(fixedDelayString = "${fabula.socket.session-check-interval:30s}")
    public void check() {
        var all = connections.all();
        Set<UUID> ids = all.stream().map(c -> c.principal().sessionId()).collect(Collectors.toSet());
        Set<UUID> valid = sessions.stillValid(ids);
        all.stream().filter(c -> !valid.contains(c.principal().sessionId())).forEach(connections::close);
    }
}
