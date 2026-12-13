package com.fabula.api.channel;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditEvent;
import com.fabula.api.audit.AuditEventRepository;
import com.fabula.api.notification.Notification;
import com.fabula.api.notification.NotificationRepository;
import com.fabula.api.notification.NotificationType;
import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.RealtimeCapture;
import com.fabula.api.support.TestData.Actor;
import com.fabula.api.workspace.WorkspaceSettingsRepository;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ChannelTest extends IntegrationTest {
    @Autowired WorkspaceSettingsRepository settings;
    @Autowired AuditEventRepository audit;
    @Autowired NotificationRepository notifications;
    @Autowired ChannelMembershipRepository channelMemberships;

    Actor admin, alice, bob;
    RealtimeCapture cap;

    @BeforeEach
    void setUp() {
        admin = data.registerWorkspace(mvc);
        alice = data.addMember(mvc, admin.workspaceId(), "Alice");
        bob = data.addMember(mvc, admin.workspaceId(), "Bob");
        cap = new RealtimeCapture(realtime);
    }

    @AfterEach
    void tearDown() {
        cap.close();
    }

    String create(Actor who, String name, String visibility) {
        Api.Res r = who.api().post(who.ws("/channels"), Map.of("name", name, "visibility", visibility));
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.str("$.id");
    }

    String create(Actor who, String name) {
        return create(who, name, "PUBLIC");
    }

    String ch(Actor who, String id, String rest) {
        return who.ws("/channels/" + id + rest);
    }

    // ---------- FR-CH-01, BR-12 ----------

    @Test
    void creatorBecomesMemberAndManager() {
        Api.Res r = alice.api().post(alice.ws("/channels"), Map.of("name", "general", "visibility", "PUBLIC", "description", "Everything"));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.str("$.name")).isEqualTo("general");
        assertThat(r.str("$.description")).isEqualTo("Everything");
        assertThat(r.str("$.myRole")).isEqualTo("MANAGER");
        assertThat(r.<Integer>json("$.memberCount")).isEqualTo(1);
    }

    @Test
    void rejectsDuplicateNamesCaseInsensitively() {
        create(alice, "Design");
        Api.Res r = bob.api().post(bob.ws("/channels"), Map.of("name", "design", "visibility", "PRIVATE"));
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("CHANNEL_NAME_TAKEN");
    }

    @Test
    void validatesNameAndDescriptionLength() {
        assertThat(alice.api().post(alice.ws("/channels"), Map.of("name", "x".repeat(81), "visibility", "PUBLIC")).status()).isEqualTo(422);
        assertThat(alice.api().post(alice.ws("/channels"), Map.of("name", "  ", "visibility", "PUBLIC")).status()).isEqualTo(422);
        assertThat(alice.api().post(alice.ws("/channels"), Map.of("name", "ok", "visibility", "PUBLIC", "description", "d".repeat(251))).status())
                .isEqualTo(422);
    }

    @Test
    void enforcesThePerUserCreationLimit() {
        var s = settings.findById(admin.workspaceId()).orElseThrow();
        s.setMaxChannelsPerUser(2);
        settings.save(s);
        create(alice, "a1");
        create(alice, "a2");
        Api.Res r = alice.api().post(alice.ws("/channels"), Map.of("name", "a3", "visibility", "PUBLIC"));
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("CHANNEL_LIMIT_REACHED");
        create(bob, "b1");
    }

    // ---------- FR-CH-03, BR-02, BR-04 ----------

    @Test
    void listsMyChannelsAlphabeticallyWithArchivedSeparately() {
        create(alice, "zeta");
        create(alice, "Alpha");
        String old = create(alice, "beta");
        alice.api().post(ch(alice, old, "/archive"));
        Api.Res r = alice.api().get(alice.ws("/channels"));
        assertThat(r.<String>list("$.channels[*].name")).containsExactly("Alpha", "zeta");
        assertThat(r.<String>list("$.archivedChannels[*].name")).containsExactly("beta");
    }

    @Test
    void browseShowsOnlyNonArchivedPublicChannelsWithSearch() {
        create(alice, "marketing");
        create(alice, "market-research");
        create(alice, "secret", "PRIVATE");
        String arch = create(alice, "old-market");
        alice.api().post(ch(alice, arch, "/archive"));
        Api.Res all = bob.api().get(bob.ws("/channels/browse"));
        assertThat(all.<String>list("$.items[*].name")).containsExactly("market-research", "marketing");
        assertThat(all.<Boolean>json("$.items[0].isMember")).isFalse();
        Api.Res q = bob.api().get(bob.ws("/channels/browse?q=RESEARCH"));
        assertThat(q.<String>list("$.items[*].name")).containsExactly("market-research");
    }

    @Test
    void joiningAPublicChannelWorksPrivateChannelsAreHidden() {
        String pub = create(alice, "pub");
        String priv = create(alice, "priv", "PRIVATE");
        Api.Res join = bob.api().post(ch(bob, pub, "/join"));
        assertThat(join.status()).isEqualTo(200);
        assertThat(join.str("$.myRole")).isEqualTo("MEMBER");
        assertThat(join.<Integer>json("$.memberCount")).isEqualTo(2);
        assertThat(cap.ofType("membership.changed")).hasSize(1);
        assertThat(bob.api().get(ch(bob, priv, "")).status()).isEqualTo(404);
        assertThat(bob.api().post(ch(bob, priv, "/join")).status()).isEqualTo(404);
        assertThat(bob.api().post(ch(bob, pub, "/join")).code()).isEqualTo("ALREADY_CHANNEL_MEMBER");
    }

    @Test
    void administratorsSeePrivateChannelsInGhostMode() {
        String priv = create(alice, "priv", "PRIVATE");
        Api.Res r = admin.api().get(ch(admin, priv, ""));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.<Boolean>json("$.isGhost")).isTrue();
    }

    // ---------- FR-CH-04, BR-03 ----------

    @Test
    void membersCanLeaveButTheLastManagerCannot() {
        String c = create(alice, "team");
        bob.api().post(ch(bob, c, "/join"));
        assertThat(alice.api().post(ch(alice, c, "/leave")).code()).isEqualTo("LAST_MANAGER");
        assertThat(bob.api().post(ch(bob, c, "/leave")).status()).isEqualTo(204);
        assertThat(bob.api().get(bob.ws("/channels")).<Object>list("$.channels")).isEmpty();
    }

    @Test
    void afterLeavingAPrivateChannelTheUserCannotRejoinAlone() {
        String c = create(alice, "p", "PRIVATE");
        ChannelMembership m = new ChannelMembership();
        m.setChannelId(UUID.fromString(c));
        m.setUserId(bob.userId());
        channelMemberships.save(m);
        assertThat(bob.api().post(ch(bob, c, "/leave")).status()).isEqualTo(204);
        assertThat(bob.api().post(ch(bob, c, "/join")).status()).isEqualTo(404);
    }

    // ---------- FR-CH-07..09 ----------

    @Test
    void managersRenameMembersCannotAndMembersAreNotified() {
        String c = create(alice, "old");
        bob.api().post(ch(bob, c, "/join"));
        assertThat(bob.api().patch(ch(bob, c, ""), Map.of("name", "hack")).status()).isEqualTo(403);
        Api.Res r = alice.api().patch(ch(alice, c, ""), Map.of("name", "new", "description", "desc"));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.str("$.name")).isEqualTo("new");
        assertThat(r.str("$.description")).isEqualTo("desc");
        assertThat(notifications.findAll()).extracting(Notification::getType).contains(NotificationType.CHANNEL_RENAMED);
        assertThat(cap.ofType("channel.updated").get(0).event().payload().toString()).contains("RENAMED");
    }

    @Test
    void administratorsCanEditAnyChannel() {
        String c = create(alice, "x", "PRIVATE");
        assertThat(admin.api().patch(ch(admin, c, ""), Map.of("description", "by admin")).status()).isEqualTo(200);
    }

    @Test
    void archivedChannelsAreReadOnlyUntilRestoredAndBothAreAudited() {
        String c = create(alice, "arch");
        assertThat(alice.api().post(ch(alice, c, "/archive")).<Boolean>json("$.isArchived")).isTrue();
        Api.Res edit = alice.api().patch(ch(alice, c, ""), Map.of("name", "nope"));
        assertThat(edit.status()).isEqualTo(409);
        assertThat(edit.code()).isEqualTo("CHANNEL_ARCHIVED");
        assertThat(alice.api().post(ch(alice, c, "/restore")).<Boolean>json("$.isArchived")).isFalse();
        assertThat(alice.api().patch(ch(alice, c, ""), Map.of("name", "yes")).status()).isEqualTo(200);
        assertThat(audit.findAll().stream().sorted(Comparator.comparing(AuditEvent::getOccurredAt)).map(AuditEvent::getAction))
                .containsExactly(AuditAction.CHANNEL_ARCHIVED, AuditAction.CHANNEL_RESTORED);
    }

    @Test
    void deleteRequiresTheExactNameAndHidesTheChannelForEveryone() {
        String c = create(alice, "Doomed");
        bob.api().post(ch(bob, c, "/join"));
        assertThat(alice.api().delete(ch(alice, c, ""), Map.of("confirmName", "doomed")).status()).isEqualTo(422);
        assertThat(bob.api().delete(ch(bob, c, ""), Map.of("confirmName", "Doomed")).status()).isEqualTo(403);
        assertThat(alice.api().delete(ch(alice, c, ""), Map.of("confirmName", "Doomed")).status()).isEqualTo(204);
        assertThat(bob.api().get(ch(bob, c, "")).status()).isEqualTo(404);
        assertThat(bob.api().get(bob.ws("/channels")).<Object>list("$.channels")).isEmpty();
        create(alice, "doomed"); // the name can be reused
        assertThat(audit.findAll()).extracting(AuditEvent::getAction).contains(AuditAction.CHANNEL_DELETED);
        assertThat(notifications.findAll()).anyMatch(n -> n.getRecipientUserId().equals(bob.userId())
                && n.getType() == NotificationType.CHANNEL_DELETED && n.getText().contains("Doomed"));
    }

    @Test
    void cannotAccessChannelsOfAnotherWorkspace() { // NFR-SEC-01
        Actor other = data.registerWorkspace(mvc);
        String c = create(alice, "mine");
        assertThat(other.api().get(other.ws("/channels/" + c)).status()).isEqualTo(404);
        assertThat(other.api().get(ch(alice, c, "")).code()).isEqualTo("WORKSPACE_MISMATCH");
    }
}
