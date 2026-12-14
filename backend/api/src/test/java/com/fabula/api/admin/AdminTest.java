package com.fabula.api.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.auth.ClientType;
import com.fabula.api.jobs.CleanupJob;
import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.RealtimeCapture;
import com.fabula.api.support.TestData.Actor;
import com.fabula.api.workspace.WorkspaceRole;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** FR-ADM-03, 04, 05, 07, 08, 09 and BR-17, BR-20 */
class AdminTest extends IntegrationTest {
    @Autowired CleanupJob cleanup;

    Actor admin, alice, bob;

    @BeforeEach
    void setUp() {
        admin = data.registerWorkspace(mvc);
        alice = data.addMember(mvc, admin.workspaceId(), "alice@acme.test", "Alice", null, null);
        bob = data.addMember(mvc, admin.workspaceId(), "bob@acme.test", "Bob", null, null);
    }

    String adm(String rest) {
        return admin.ws("/admin" + rest);
    }

    String channel(Actor who, String name, String visibility) {
        return who.api().post(who.ws("/channels"), Map.of("name", name, "visibility", visibility)).str("$.id");
    }

    String send(Actor who, String channelId, String body) {
        return who.api().post(who.ws("/channels/" + channelId + "/messages"),
                Map.of("clientMessageId", UUID.randomUUID().toString(), "body", body)).str("$.id");
    }

    @Test
    void directorySearchesAndFilters() {
        var all = admin.api().get(adm("/users"));
        assertThat(all.<String>list("$.items[*].displayName")).containsExactly("Ada Admin", "Alice", "Bob");
        assertThat(all.<String>list("$.items[*].role")).containsExactly("ADMINISTRATOR", "MEMBER", "MEMBER");
        assertThat(all.<String>list("$.items[*].registeredAt")).doesNotContainNull();
        assertThat(admin.api().get(adm("/users?q=BOB@acme")).<String>list("$.items[*].displayName")).containsExactly("Bob");
        assertThat(admin.api().get(adm("/users?q=ali")).<String>list("$.items[*].displayName")).containsExactly("Alice");

        admin.api().post(adm("/users/" + bob.userId() + "/deactivate"));
        assertThat(admin.api().get(adm("/users?status=DEACTIVATED")).<String>list("$.items[*].displayName")).containsExactly("Bob");
        assertThat(admin.api().get(adm("/users?status=ACTIVE")).<String>list("$.items[*].displayName")).containsExactly("Ada Admin", "Alice");
    }

    @Test
    void adminFunctionsAreForAdministratorsInTheWebClientOnly() {
        assertThat(alice.api().get(alice.ws("/admin/users")).status()).isEqualTo(403);
        assertThat(alice.api().get(alice.ws("/admin/audit-log")).status()).isEqualTo(403);
        Actor mobileAdmin = data.addMemberSession(mvc, admin, ClientType.ANDROID);
        for (String path : List.of("/users", "/settings", "/channels")) {
            assertThat(mobileAdmin.api().get(adm(path)).code()).isEqualTo("WEB_CLIENT_ONLY");
        }
        // Ghost mode is web-only too.
        String priv = channel(alice, "secret", "PRIVATE");
        assertThat(mobileAdmin.api().get(admin.ws("/channels/" + priv)).code()).isEqualTo("CHANNEL_NOT_FOUND");
        assertThat(admin.api().get(admin.ws("/channels/" + priv)).<Boolean>json("$.isGhost")).isTrue();
    }

    @Test
    void roleChangeAppliesAtOnceNotifiesAndIsAudited() {
        var res = admin.api().patch(adm("/users/" + alice.userId() + "/role"), Map.of("role", "ADMINISTRATOR"));
        assertThat(res.str("$.role")).isEqualTo("ADMINISTRATOR");
        // Same session, new rights.
        assertThat(alice.api().get(alice.ws("/admin/users")).status()).isEqualTo(200);
        assertThat(alice.api().get(alice.ws("/notifications")).<String>list("$.items[*].type"))
                .containsExactly("WORKSPACE_ROLE_CHANGED");
        var log = admin.api().get(adm("/audit-log?action=ROLE_CHANGED"));
        assertThat(log.str("$.items[0].target.label")).isEqualTo("Alice");
        assertThat(log.str("$.items[0].actor.displayName")).isEqualTo("Ada Admin");
        assertThat(log.str("$.items[0].details.to")).isEqualTo("ADMINISTRATOR");
    }

    @Test
    void lastActiveAdministratorCannotBeDemotedOrDeactivated() {
        assertThat(admin.api().patch(adm("/users/" + admin.userId() + "/role"), Map.of("role", "MEMBER")).code())
                .isEqualTo("LAST_ADMINISTRATOR");
        assertThat(admin.api().post(adm("/users/" + admin.userId() + "/deactivate")).code()).isEqualTo("LAST_ADMINISTRATOR");
        admin.api().patch(adm("/users/" + alice.userId() + "/role"), Map.of("role", "ADMINISTRATOR"));
        assertThat(admin.api().patch(adm("/users/" + admin.userId() + "/role"), Map.of("role", "MEMBER")).status()).isEqualTo(200);
    }

    @Test
    void deactivationEndsSessionsAndReactivationRestoresMemberships() {
        String ch = channel(admin, "general", "PUBLIC");
        bob.api().post(admin.ws("/channels/" + ch + "/join"));
        send(bob, ch, "hello from bob");
        try (RealtimeCapture cap = new RealtimeCapture(realtime)) {
            assertThat(admin.api().post(adm("/users/" + bob.userId() + "/deactivate")).str("$.status")).isEqualTo("DEACTIVATED");
            UUID bobSession = jdbc.sql("SELECT id FROM auth_session WHERE user_id = ?").param(bob.userId()).query(UUID.class).single();
            assertThat(cap.revokedSessions).contains(bobSession);
        }
        assertThat(bob.api().get(bob.ws("/channels")).code()).isEqualTo("SESSION_INVALID");
        // Past messages show the author as deactivated.
        var msgs = admin.api().get(admin.ws("/channels/" + ch + "/messages"));
        assertThat(msgs.<Boolean>json("$.items[0].author.deactivated")).isTrue();
        // Deactivated users receive no notifications.
        admin.api().post(admin.ws("/channels/" + ch + "/archive"));
        assertThat(notificationsOf(bob)).isZero();

        admin.api().post(adm("/users/" + bob.userId() + "/reactivate"));
        Actor bobAgain = data.addMemberSession(mvc, bob, ClientType.WEB);
        assertThat(bobAgain.api().get(bob.ws("/channels")).<String>list("$.archivedChannels[*].name")).containsExactly("general");

        var log = admin.api().get(adm("/users/" + bob.userId() + "/events"));
        assertThat(log.<String>list("$.items[*].action")).containsExactly("USER_REACTIVATED", "USER_DEACTIVATED");
    }

    long notificationsOf(Actor a) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE recipient_user_id = ?").param(a.userId()).query(Long.class).single();
    }

    @Test
    void lastChannelManagerNeedsAReplacementBeforeDeactivation() {
        String team = channel(alice, "team", "PRIVATE");
        alice.api().post(alice.ws("/channels/" + team + "/members"), Map.of("userId", bob.userId().toString()));
        String solo = channel(alice, "solo", "PUBLIC");

        var check = admin.api().get(adm("/users/" + alice.userId() + "/deactivation-check"));
        assertThat(check.<String>list("$.channelsNeedingManager[*].name")).containsExactly("solo", "team");
        assertThat(check.<String>list("$.channelsNeedingManager[1].members[*].displayName")).containsExactly("Bob");

        var refused = admin.api().post(adm("/users/" + alice.userId() + "/deactivate"),
                Map.of("replacements", List.of(Map.of("channelId", team, "userId", bob.userId().toString()))));
        assertThat(refused.code()).isEqualTo("REPLACEMENT_MANAGER_REQUIRED");
        assertThat(refused.str("$.message")).contains("#solo");

        var ok = admin.api().post(adm("/users/" + alice.userId() + "/deactivate"), Map.of("replacements", List.of(
                Map.of("channelId", team, "userId", bob.userId().toString()),
                Map.of("channelId", solo, "userId", bob.userId().toString()))));
        assertThat(ok.status()).isEqualTo(200);
        // The administrator did not become manager; Bob did, in both channels.
        var channels = bob.api().get(bob.ws("/channels"));
        assertThat(channels.<String>list("$.channels[*].myRole")).containsExactly("MANAGER", "MANAGER");
        var all = admin.api().get(adm("/channels"));
        assertThat(all.<String>list("$.items[*].managers[*].displayName")).doesNotContain("Ada Admin");
    }

    @Test
    void auditLogDeletedMessagesCarryMentionsUntilTheContentIsPurged() {
        String ch = channel(alice, "general", "PUBLIC");
        bob.api().post(bob.ws("/channels/" + ch + "/join"));
        String msg = send(alice, ch, "ping <@" + bob.userId() + ">");
        admin.api().post(admin.ws("/channels/" + ch + "/join"));
        admin.api().delete(admin.ws("/channels/" + ch + "/messages/" + msg));
        var log = admin.api().get(adm("/audit-log?action=MESSAGE_DELETED_BY_MODERATOR"));
        assertThat(log.<String>list("$.items[0].deletedMessage.mentions[*].id")).containsExactly(bob.userId().toString());
        assertThat(log.<String>list("$.items[0].deletedMessage.mentions[*].displayName")).containsExactly("Bob");
        assertThat(log.<Boolean>list("$.items[0].deletedMessage.mentions[*].deactivated")).containsExactly(false);

        jdbc.sql("UPDATE message SET deleted_at = now() - interval '400 days' WHERE id = ?").param(UUID.fromString(msg)).update();
        cleanup.run();
        var purged = admin.api().get(adm("/audit-log?action=MESSAGE_DELETED_BY_MODERATOR"));
        assertThat(purged.str("$.items[0].deletedMessage.content")).isNull();
        assertThat(purged.<Object>list("$.items[0].deletedMessage.mentions")).isEmpty();
    }

    @Test
    void auditLogShowsDeletedMessageContentAndFilters() {
        String ch = channel(alice, "general", "PUBLIC");
        String msg = send(alice, ch, "a secret thought");
        admin.api().post(admin.ws("/channels/" + ch + "/join"));
        admin.api().delete(admin.ws("/channels/" + ch + "/messages/" + msg));
        String own = send(alice, ch, "my own");
        alice.api().delete(alice.ws("/channels/" + ch + "/messages/" + own)); // authors deleting their own are not audited

        var log = admin.api().get(adm("/audit-log?action=MESSAGE_DELETED_BY_MODERATOR"));
        assertThat(log.<List<?>>json("$.items")).hasSize(1);
        assertThat(log.str("$.items[0].deletedMessage.content")).isEqualTo("a secret thought");
        assertThat(log.str("$.items[0].deletedMessage.author.displayName")).isEqualTo("Alice");
        assertThat(log.str("$.items[0].deletedMessage.deletedBy.displayName")).isEqualTo("Ada Admin");
        assertThat(log.str("$.items[0].deletedMessage.channel.name")).isEqualTo("general");
        assertThat(log.str("$.items[0].deletedMessage.deletedAt")).isNotNull();

        assertThat(admin.api().get(adm("/audit-log?actorUserId=" + alice.userId())).<List<?>>json("$.items")).isEmpty();
        assertThat(admin.api().get(adm("/audit-log?from=2000-01-01T00:00:00Z&to=2000-01-02T00:00:00Z")).<List<?>>json("$.items")).isEmpty();
        assertThat(admin.api().get(adm("/audit-log?from=2000-01-01T00:00:00Z")).<List<?>>json("$.items")).isNotEmpty();
    }

    @Test
    void auditLogPagesBy50NewestFirst() {
        for (int i = 0; i < 53; i++) {
            jdbc.sql("""
                    INSERT INTO audit_event (id, workspace_id, actor_user_id, target_type, target_id, action, occurred_at)
                    VALUES (?, ?, ?, 'WORKSPACE', ?, 'WORKSPACE_SETTINGS_CHANGED', now() - make_interval(mins => ?))""")
                    .params(UUID.randomUUID(), admin.workspaceId(), admin.userId(), admin.workspaceId(), i).update();
        }
        var first = admin.api().get(adm("/audit-log"));
        List<String> times = first.list("$.items[*].occurredAt");
        assertThat(times).hasSize(50);
        assertThat(times).isSortedAccordingTo((a, b) -> b.compareTo(a));
        var second = admin.api().get(adm("/audit-log?cursor=" + first.str("$.nextCursor")));
        assertThat(second.<List<?>>json("$.items")).hasSizeGreaterThanOrEqualTo(3);
        assertThat(second.<Object>json("$.nextCursor")).isNull();
    }

    @Test
    void settingsAreValidatedAppliedAndAudited() {
        assertThat(admin.api().get(adm("/settings")).<Integer>json("$.auditRetentionDays")).isEqualTo(90);
        assertThat(admin.api().put(adm("/settings"), Map.of("auditRetentionDays", 29)).status()).isEqualTo(422);
        assertThat(admin.api().put(adm("/settings"), Map.of("auditRetentionDays", 3651)).status()).isEqualTo(422);
        var s = admin.api().put(adm("/settings"), Map.of("auditRetentionDays", 30, "maxChannelsPerUser", 1));
        assertThat(s.<Integer>json("$.maxChannelsPerUser")).isEqualTo(1);
        channel(alice, "one", "PUBLIC");
        assertThat(alice.api().post(alice.ws("/channels"), Map.of("name", "two", "visibility", "PUBLIC")).code())
                .isEqualTo("CHANNEL_LIMIT_REACHED");
        var log = admin.api().get(adm("/audit-log?action=WORKSPACE_SETTINGS_CHANGED"));
        assertThat(log.<Integer>json("$.items[0].details.auditRetentionDaysTo")).isEqualTo(30);
        assertThat(log.str("$.items[0].target.label")).isEqualTo("Acme");
    }

    @Test
    void allChannelsViewAndGhostMode() {
        String priv = channel(alice, "secret", "PRIVATE");
        send(alice, priv, "hidden");
        channel(bob, "open", "PUBLIC");
        admin.api().post(admin.ws("/channels/" + priv + "/archive"));
        admin.api().post(admin.ws("/channels/" + priv + "/restore"));

        var all = admin.api().get(adm("/channels"));
        assertThat(all.<String>list("$.items[*].name")).containsExactly("open", "secret");
        assertThat(all.<String>list("$.items[1].managers[*].displayName")).containsExactly("Alice");
        assertThat(all.<Integer>json("$.items[1].memberCount")).isEqualTo(1);
        assertThat(all.<String>json("$.items[1].visibility")).isEqualTo("PRIVATE");
        assertThat(all.<Boolean>json("$.items[1].isMember")).isFalse();

        // Ghost mode: read and moderate, but no posting.
        Api.Res msgs = admin.api().get(admin.ws("/channels/" + priv + "/messages"));
        assertThat(msgs.<String>list("$.items[*].body")).containsExactly("hidden");
        assertThat(admin.api().post(admin.ws("/channels/" + priv + "/messages"),
                Map.of("clientMessageId", UUID.randomUUID().toString(), "body", "hi")).status()).isEqualTo(403);
        assertThat(admin.api().get(adm("/audit-log?action=CHANNEL_ARCHIVED")).str("$.items[0].target.label")).isEqualTo("secret");
    }
}
