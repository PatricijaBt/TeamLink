package com.fabula.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SocketServiceTest {
    @LocalServerPort int port;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired PresenceTracker presence;
    @Autowired SessionWatcher watcher;

    UUID workspaceId;
    User alice, bob;
    final List<Client> clients = new java.util.ArrayList<>();

    record User(UUID id, UUID sessionId, String token) {}

    /** A test WebSocket client that records what it receives. */
    class Client extends TextWebSocketHandler {
        final BlockingQueue<JsonNode> received = new LinkedBlockingQueue<>();
        final CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
        WebSocketSession session;

        @Override
        protected void handleTextMessage(WebSocketSession s, TextMessage m) {
            received.add(json.readTree(m.getPayload()));
        }

        @Override
        public void afterConnectionClosed(WebSocketSession s, CloseStatus status) {
            closed.complete(status);
        }

        JsonNode next(String type) throws InterruptedException {
            long end = System.currentTimeMillis() + 5_000;
            while (System.currentTimeMillis() < end) {
                JsonNode n = received.poll(100, TimeUnit.MILLISECONDS);
                if (n != null && type.equals(n.path("type").asString())) return n;
            }
            throw new AssertionError("No " + type + " received");
        }

        /** Next presence.changed about this user (own presence events also arrive). */
        String presenceOf(UUID userId) throws InterruptedException {
            while (true) {
                JsonNode n = next("presence.changed");
                if (n.path("payload").path("userId").asString().equals(userId.toString())) return n.path("payload").path("status").asString();
            }
        }

        boolean receivesNothing(String type) throws InterruptedException {
            Thread.sleep(700);
            return received.stream().noneMatch(n -> type.equals(n.path("type").asString()));
        }

        void send(String text) throws Exception {
            session.sendMessage(new TextMessage(text));
        }
    }

    Client connect(String token) throws Exception {
        Client c = new Client();
        c.session = new StandardWebSocketClient().execute(c, null, URI.create("ws://localhost:" + port + "/ws?token=" + token))
                .get(5, TimeUnit.SECONDS);
        clients.add(c);
        return c;
    }

    User user(String name) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.sql("INSERT INTO app_user (id, email, display_name, password_hash, created_at, updated_at) VALUES (?, ?, ?, 'x', ?, ?)")
                .params(id, name + "-" + id + "@test", name, now, now).update();
        if (workspaceId == null) {
            workspaceId = UUID.randomUUID();
            jdbc.sql("INSERT INTO workspace (id, name, created_by_user_id, created_at) VALUES (?, 'Acme', ?, ?)")
                    .params(workspaceId, id, now).update();
        }
        jdbc.sql("INSERT INTO workspace_membership (id, workspace_id, user_id, role, status, joined_at) VALUES (?, ?, ?, 'MEMBER', 'ACTIVE', ?)")
                .params(UUID.randomUUID(), workspaceId, id, now).update();
        return session(id);
    }

    User session(UUID userId) {
        UUID sid = UUID.randomUUID();
        String token = UUID.randomUUID() + "-" + UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.sql("""
                INSERT INTO auth_session (id, user_id, workspace_id, token_hash, client_type, last_activity_at, expires_at, created_at)
                VALUES (?, ?, ?, ?, 'WEB', ?, ?, ?)""")
                .params(sid, userId, workspaceId, SessionLookup.sha256(token), now, Timestamp.from(Instant.now().plusSeconds(3600)), now)
                .update();
        return new User(userId, sid, token);
    }

    void publish(Map<String, ?> message) {
        Long id = jdbc.sql("INSERT INTO realtime_outbox (payload) VALUES (CAST(? AS jsonb)) RETURNING id")
                .param(json.writeValueAsString(message)).query(Long.class).single();
        jdbc.sql("SELECT pg_notify('fabula_realtime', ?)").param(id.toString()).query(String.class).single();
    }

    Map<String, Object> event(String type, List<UUID> recipients) {
        return Map.of("kind", "event", "recipientUserIds", recipients, "event", Map.of(
                "eventId", UUID.randomUUID(), "type", type, "occurredAt", Instant.now().toString(),
                "workspaceId", workspaceId, "payload", Map.of("hello", "world")));
    }

    @BeforeEach
    void setUp() {
        List<String> tables = jdbc.sql("""
                SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history'""")
                .query(String.class).list();
        jdbc.sql("TRUNCATE " + String.join(", ", tables) + " CASCADE").update();
        alice = user("Alice");
        bob = user("Bob");
    }

    @AfterEach
    void tearDown() throws Exception {
        for (Client c : clients) if (c.session.isOpen()) c.session.close();
        Thread.sleep(100);
        presence.refreshAll();
    }

    @Test
    void invalidTokensAreRefused() {
        assertThatThrownBy(() -> connect("nope")).hasStackTraceContaining("401");
        jdbc.sql("UPDATE auth_session SET revoked_at = now() WHERE id = ?").param(alice.sessionId()).update();
        assertThatThrownBy(() -> connect(alice.token())).hasStackTraceContaining("401");
        jdbc.sql("UPDATE workspace_membership SET status = 'DEACTIVATED' WHERE user_id = ?").param(bob.id()).update();
        assertThatThrownBy(() -> connect(bob.token())).hasStackTraceContaining("401");
    }

    @Test
    void eventsReachOnlyTheirRecipientsOnEveryDevice() throws Exception {
        Client a1 = connect(alice.token());
        Client a2 = connect(session(alice.id()).token());
        Client b = connect(bob.token());
        publish(event("message.created", List.of(alice.id())));
        JsonNode e = a1.next("message.created");
        assertThat(e.path("workspaceId").asString()).isEqualTo(workspaceId.toString());
        assertThat(e.path("eventId").asString()).isNotBlank();
        assertThat(e.path("payload").path("hello").asString()).isEqualTo("world");
        a2.next("message.created");
        assertThat(b.receivesNothing("message.created")).isTrue();
    }

    @Test
    void revokedSessionsAreDisconnectedOthersStay() throws Exception {
        Client a1 = connect(alice.token());
        User other = session(alice.id());
        Client a2 = connect(other.token());
        publish(Map.of("kind", "sessions.revoked", "sessionIds", List.of(alice.sessionId())));
        assertThat(a1.closed.get(5, TimeUnit.SECONDS).getCode()).isEqualTo(4001);
        assertThat(a2.session.isOpen()).isTrue();

        // Safety net: an expired session is closed by the periodic check.
        jdbc.sql("UPDATE auth_session SET expires_at = now() - interval '1 second' WHERE id = ?").param(other.sessionId()).update();
        watcher.check();
        assertThat(a2.closed.get(5, TimeUnit.SECONDS).getCode()).isEqualTo(4001);
    }

    String storedPresence(UUID userId) {
        return jdbc.sql("SELECT status FROM user_presence WHERE user_id = ?").param(userId).query(String.class).optional().orElse("OFFLINE");
    }

    @Test
    void presenceOnlineAwayOffline() throws Exception {
        Client b = connect(bob.token());
        Client a = connect(alice.token());
        assertThat(b.presenceOf(alice.id())).isEqualTo("ONLINE");
        assertThat(storedPresence(alice.id())).isEqualTo("ONLINE");

        // 5 minutes without activity -> AWAY
        jdbc.sql("UPDATE auth_session SET last_activity_at = now() - interval '6 minutes' WHERE user_id = ?").param(alice.id()).update();
        presence.refreshAll();
        assertThat(b.presenceOf(alice.id())).isEqualTo("AWAY");
        assertThat(storedPresence(alice.id())).isEqualTo("AWAY");

        a.session.close();
        assertThat(b.presenceOf(alice.id())).isEqualTo("OFFLINE");
        assertThat(storedPresence(alice.id())).isEqualTo("OFFLINE");
    }

    @Test
    void pingIsAnsweredWithPong() throws Exception {
        Client a = connect(alice.token());
        a.send("{\"type\":\"ping\"}");
        a.next("pong");
    }
}
