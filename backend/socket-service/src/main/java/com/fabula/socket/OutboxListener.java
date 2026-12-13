package com.fabula.socket;

import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Receives what the API publishes: listens on {@code fabula_realtime}, reads new rows of
 * {@code realtime_outbox} in order and delivers them. Rows are read by id, so a missed
 * notification only delays delivery until the next one or the next poll.
 */
@Component
public class OutboxListener implements SmartLifecycle {
    public static final String CHANNEL = "fabula_realtime";
    private static final Logger log = LoggerFactory.getLogger(OutboxListener.class);

    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Connections connections;
    private final SocketProperties props;
    private final AtomicLong lastId = new AtomicLong();
    private volatile boolean running;
    private Thread thread;

    public OutboxListener(DataSource dataSource, JdbcClient jdbc, ObjectMapper json, Connections connections, SocketProperties props) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.json = json;
        this.connections = connections;
        this.props = props;
    }

    @Override
    public void start() {
        // Nobody is connected yet, so older rows have no recipients.
        lastId.set(jdbc.sql("SELECT COALESCE(max(id), 0) FROM realtime_outbox").query(Long.class).single());
        running = true;
        thread = new Thread(this::listen, "outbox-listener");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void listen() {
        while (running) {
            try (Connection c = dataSource.getConnection()) {
                try (Statement st = c.createStatement()) {
                    st.execute("LISTEN " + CHANNEL);
                }
                PGConnection pg = c.unwrap(PGConnection.class);
                drain();
                while (running) {
                    var notes = pg.getNotifications(5_000);
                    if (notes != null && notes.length > 0) drain();
                }
            } catch (Exception e) {
                if (!running) return;
                log.warn("Outbox listener connection lost, retrying: {}", e.getMessage());
                try {
                    Thread.sleep(1_000);
                } catch (InterruptedException ie) {
                    return;
                }
            }
        }
    }

    /** Delivers every row after the last delivered one; also runs on a timer as a fallback. */
    @Scheduled(fixedDelay = 5_000)
    public synchronized void drain() {
        List<Row> rows = jdbc.sql("SELECT id, payload::text FROM realtime_outbox WHERE id > ? ORDER BY id LIMIT 1000")
                .param(lastId.get()).query((rs, i) -> new Row(rs.getLong(1), rs.getString(2))).list();
        for (Row r : rows) {
            try {
                deliver(json.readTree(r.payload()));
            } catch (Exception e) {
                log.error("Could not deliver outbox row {}", r.id(), e);
            }
            lastId.set(r.id());
        }
    }

    private record Row(long id, String payload) {}

    private void deliver(JsonNode msg) {
        switch (msg.path("kind").asString()) {
            case "event" -> {
                JsonNode event = msg.path("event");
                UUID workspaceId = UUID.fromString(event.path("workspaceId").asString());
                Set<UUID> users = new HashSet<>();
                msg.path("recipientUserIds").forEach(n -> users.add(UUID.fromString(n.asString())));
                connections.send(workspaceId, users, json.writeValueAsString(event));
            }
            case "sessions.revoked" -> {
                Set<UUID> ids = new HashSet<>();
                msg.path("sessionIds").forEach(n -> ids.add(UUID.fromString(n.asString())));
                connections.closeSessions(ids);
            }
            default -> log.warn("Unknown outbox message kind: {}", msg.path("kind"));
        }
    }

    @Scheduled(fixedDelay = 600_000)
    public void cleanup() {
        jdbc.sql("DELETE FROM realtime_outbox WHERE created_at < ? AND id <= ?")
                .params(Timestamp.from(Instant.now().minus(props.outboxRetention())), lastId.get()).update();
    }
}
