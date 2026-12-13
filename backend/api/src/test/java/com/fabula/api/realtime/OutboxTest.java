package com.fabula.api.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.TestData.Actor;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** What the API hands to the Socket Service, and presence in the member list (FR-MSG-02, FR-MSG-11). */
class OutboxTest extends IntegrationTest {
    @Autowired ObjectMapper json;

    List<JsonNode> outbox() {
        return jdbc.sql("SELECT payload::text FROM realtime_outbox ORDER BY id").query(String.class).list().stream()
                .map(json::readTree).toList();
    }

    @Test
    void channelEventsAreStoredWithResolvedRecipients() {
        Actor admin = data.registerWorkspace(mvc);
        Actor alice = data.addMember(mvc, admin.workspaceId(), "Alice");
        Actor bob = data.addMember(mvc, admin.workspaceId(), "Bob");
        String ch = alice.api().post(alice.ws("/channels"), Map.of("name", "general", "visibility", "PUBLIC")).str("$.id");
        bob.api().post(alice.ws("/channels/" + ch + "/join"));
        alice.api().post(alice.ws("/channels/" + ch + "/messages"), Map.of("clientMessageId", UUID.randomUUID().toString(), "body", "hi"));

        JsonNode created = outbox().stream().filter(n -> n.path("event").path("type").asString().equals("message.created"))
                .findFirst().orElseThrow();
        assertThat(created.path("kind").asString()).isEqualTo("event");
        List<String> recipients = created.path("recipientUserIds").valueStream().map(JsonNode::asString).toList();
        assertThat(recipients).containsExactlyInAnyOrder(alice.userId().toString(), bob.userId().toString());
        assertThat(created.path("event").path("channelId").asString()).isEqualTo(ch);
        assertThat(created.path("event").path("payload").path("message").path("body").asString()).isEqualTo("hi");

        alice.api().post(alice.ws("/auth/logout").replace("/workspaces/" + alice.workspaceId(), ""));
        assertThat(outbox().getLast().path("kind").asString()).isEqualTo("sessions.revoked");
    }

    @Test
    void memberListShowsPresence() {
        Actor admin = data.registerWorkspace(mvc);
        Actor alice = data.addMember(mvc, admin.workspaceId(), "Alice");
        String ch = admin.api().post(admin.ws("/channels"), Map.of("name", "general", "visibility", "PUBLIC")).str("$.id");
        alice.api().post(admin.ws("/channels/" + ch + "/join"));
        jdbc.sql("INSERT INTO user_presence (workspace_id, user_id, status, changed_at) VALUES (?, ?, 'AWAY', ?)")
                .params(admin.workspaceId(), alice.userId(), Timestamp.from(Instant.now())).update();
        var members = admin.api().get(admin.ws("/channels/" + ch + "/members"));
        assertThat(members.<String>list("$.items[*].displayName")).containsExactly("Ada Admin", "Alice");
        assertThat(members.<String>list("$.items[*].presence")).containsExactly("OFFLINE", "AWAY");
    }
}
