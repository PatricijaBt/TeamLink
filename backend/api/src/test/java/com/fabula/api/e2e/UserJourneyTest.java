package com.fabula.api.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.mail.Mailer;
import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * End-to-end walk through the main user journey, using only the public HTTP API the frontend uses,
 * plus a check of what is handed to the Socket Service.
 */
class UserJourneyTest extends IntegrationTest {
    @Autowired Mailer mailer;

    List<String> outboxTypes() {
        return jdbc.sql("SELECT COALESCE(payload->'event'->>'type', payload->>'kind') FROM realtime_outbox ORDER BY id")
                .query(String.class).list();
    }

    @Test
    void fromWorkspaceRegistrationToModeration() {
        mailer.outbox.clear();
        // 1. Register a workspace; the founder is its administrator.
        var reg = anon().post("/api/v1/auth/register-workspace", Map.of("workspaceName", "Journey Inc",
                "email", "founder@journey.test", "displayName", "Fran Founder", "password", "Password123", "clientType", "WEB"));
        assertThat(reg.status()).isEqualTo(201);
        Api fran = new Api(mvc, reg.str("$.token"));
        String ws = "/api/v1/workspaces/" + reg.str("$.workspace.id");
        assertThat(reg.str("$.workspace.role")).isEqualTo("ADMINISTRATOR");

        // 2. Invite a colleague; the link arrives by email.
        assertThat(fran.post(ws + "/admin/invitations", Map.of("email", "sam@journey.test")).status()).isEqualTo(201);
        Matcher link = Pattern.compile("/invite/([A-Za-z0-9_-]+)").matcher(mailer.outbox.getLast().text());
        assertThat(link.find()).isTrue();
        String inviteToken = link.group(1);

        // 3. The colleague opens the link and registers.
        assertThat(anon().get("/api/v1/invitations/" + inviteToken).str("$.workspace.name")).isEqualTo("Journey Inc");
        var accepted = anon().post("/api/v1/invitations/" + inviteToken + "/accept",
                Map.of("displayName", "Sam Smith", "password", "Password456", "clientType", "WEB"));
        assertThat(accepted.status()).isEqualTo(200);

        // 4. Later Sam logs in with email and password.
        var login = anon().post("/api/v1/auth/login", Map.of("email", "SAM@journey.test", "password", "Password456"));
        assertThat(login.str("$.status")).isEqualTo("AUTHENTICATED");
        Api sam = new Api(mvc, login.str("$.session.token"));
        String samId = login.str("$.session.user.id");
        String franId = reg.str("$.user.id");

        // 5. Fran creates a public channel; Sam finds it and joins.
        String ch = fran.post(ws + "/channels", Map.of("name", "general", "description", "Everything", "visibility", "PUBLIC")).str("$.id");
        assertThat(sam.get(ws + "/channels/browse?q=gen").<String>list("$.items[*].name")).containsExactly("general");
        assertThat(sam.post(ws + "/channels/" + ch + "/join").status()).isEqualTo(200);

        // 6. Sam sends a message mentioning Fran (a retry is stored once).
        Map<String, String> send = Map.of("clientMessageId", UUID.randomUUID().toString(), "body", "Hi <@" + franId + ">, the report is ready");
        var sent = sam.post(ws + "/channels/" + ch + "/messages", send);
        assertThat(sent.status()).isEqualTo(201);
        assertThat(sam.post(ws + "/channels/" + ch + "/messages", send).status()).isEqualTo(200);
        String msgId = sent.str("$.id");
        assertThat(sent.<List<String>>json("$.mentionedUserIds")).containsExactly(franId);

        // 7. Fran sees the unread count, reads the history and marks the channel read.
        assertThat(fran.get(ws + "/channels").<Integer>json("$.channels[0].unreadCount")).isEqualTo(1);
        var history = fran.get(ws + "/channels/" + ch + "/messages");
        assertThat(history.<String>list("$.items[*].body")).containsExactly("Hi <@" + franId + ">, the report is ready");
        assertThat(fran.post(ws + "/channels/" + ch + "/read", Map.of("messageId", msgId)).<Integer>json("$.unreadCount")).isZero();

        // 8. Search, pin, edit.
        assertThat(fran.get(ws + "/search/messages?q=REPORT").<String>list("$.items[*].messageId")).containsExactly(msgId);
        assertThat(fran.put(ws + "/channels/" + ch + "/messages/" + msgId + "/pin").str("$.pinnedAt")).isNotNull();
        assertThat(sam.patch(ws + "/channels/" + ch + "/messages/" + msgId, Map.of("body", "Hi <@" + franId + ">, the final report is ready"))
                .<Boolean>json("$.isEdited")).isTrue();

        // 9. Fran moderates: deletes the message; the audit log keeps the original text.
        assertThat(fran.delete(ws + "/channels/" + ch + "/messages/" + msgId).status()).isEqualTo(204);
        assertThat(sam.get(ws + "/channels/" + ch + "/messages").<Boolean>json("$.items[0].isDeleted")).isTrue();
        assertThat(sam.get(ws + "/channels/" + ch + "/messages").<Object>json("$.items[0].body")).isNull();
        assertThat(sam.get(ws + "/channels/" + ch + "/pins").<List<?>>json("$.items")).isEmpty();
        var audit = fran.get(ws + "/admin/audit-log?action=MESSAGE_DELETED_BY_MODERATOR");
        assertThat(audit.str("$.items[0].deletedMessage.content")).isEqualTo("Hi <@" + franId + ">, the final report is ready");

        // 10. Fran promotes Sam to administrator; Sam is notified.
        fran.patch(ws + "/admin/users/" + samId + "/role", Map.of("role", "ADMINISTRATOR"));
        var notes = sam.get(ws + "/notifications");
        assertThat(notes.<Integer>json("$.unreadCount")).isEqualTo(1);
        sam.post(ws + "/notifications/read-all");

        // 11. Fran demotes and deactivates Sam; Sam's session ends at once.
        fran.patch(ws + "/admin/users/" + samId + "/role", Map.of("role", "MEMBER"));
        assertThat(fran.post(ws + "/admin/users/" + samId + "/deactivate").status()).isEqualTo(200);
        assertThat(sam.get(ws + "/channels").code()).isEqualTo("SESSION_INVALID");
        assertThat(anon().post("/api/v1/auth/login", Map.of("email", "sam@journey.test", "password", "Password456")).status())
                .isEqualTo(403);

        // Everything above was handed to the Socket Service, in order.
        assertThat(outboxTypes()).containsSubsequence("membership.changed", "message.created", "channel.unread", "message.updated",
                "message.deleted", "notification.created", "notification.read", "sessions.revoked");
    }
}
