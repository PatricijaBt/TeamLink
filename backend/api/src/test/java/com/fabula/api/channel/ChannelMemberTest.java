package com.fabula.api.channel;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.notification.Notification;
import com.fabula.api.notification.NotificationRepository;
import com.fabula.api.notification.NotificationType;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.TestData.Actor;
import com.fabula.api.workspace.MembershipStatus;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** FR-CH-05, BR-03 */
class ChannelMemberTest extends IntegrationTest {
    @Autowired NotificationRepository notifications;
    @Autowired WorkspaceMembershipRepository workspaceMemberships;
    Actor admin, alice, bob, carol;
    String channelId;

    @BeforeEach
    void setUp() {
        admin = data.registerWorkspace(mvc);
        alice = data.addMember(mvc, admin.workspaceId(), "alice@acme.test", "Alice", null, null);
        bob = data.addMember(mvc, admin.workspaceId(), "bob@acme.test", "Bob", null, null);
        carol = data.addMember(mvc, admin.workspaceId(), "carol@acme.test", "Carol", null, null);
        channelId = alice.api().post(alice.ws("/channels"), Map.of("name", "team", "visibility", "PRIVATE")).str("$.id");
    }

    String url(String rest) {
        return admin.ws("/channels/" + channelId + rest);
    }

    List<NotificationType> notes(Actor a) {
        return notifications.findAll().stream().filter(n -> n.getRecipientUserId().equals(a.userId()))
                .map(Notification::getType).toList();
    }

    @Test
    void managersFindCandidatesAndAddThemAndTheUserIsNotified() {
        assertThat(alice.api().get(url("/member-candidates?q=BOB")).<String>list("$.items[*].displayName")).containsExactly("Bob");
        assertThat(alice.api().get(url("/member-candidates?q=carol@")).<String>list("$.items[*].displayName")).containsExactly("Carol");
        assertThat(alice.api().post(url("/members"), Map.of("userId", bob.userId().toString())).status()).isEqualTo(204);
        assertThat(notes(bob)).containsExactly(NotificationType.CHANNEL_MEMBER_ADDED);
        var members = bob.api().get(url("/members"));
        assertThat(members.<String>list("$.items[*].displayName")).containsExactly("Alice", "Bob");
        assertThat(members.<String>list("$.items[*].role")).containsExactly("MANAGER", "MEMBER");
        assertThat(alice.api().post(url("/members"), Map.of("userId", bob.userId().toString())).code()).isEqualTo("ALREADY_CHANNEL_MEMBER");
    }

    @Test
    void regularMembersCannotManageMembers() {
        alice.api().post(url("/members"), Map.of("userId", bob.userId().toString()));
        assertThat(bob.api().post(url("/members"), Map.of("userId", carol.userId().toString())).status()).isEqualTo(403);
        assertThat(bob.api().get(url("/member-candidates")).status()).isEqualTo(403);
    }

    @Test
    void deactivatedWorkspaceMembersCannotBeAdded() {
        var m = workspaceMemberships.findByWorkspaceIdAndUserId(admin.workspaceId(), carol.userId()).orElseThrow();
        m.setStatus(MembershipStatus.DEACTIVATED);
        workspaceMemberships.save(m);
        assertThat(alice.api().post(url("/members"), Map.of("userId", carol.userId().toString())).status()).isEqualTo(422);
    }

    @Test
    void promoteDemoteAndLastManagerSafeguards() {
        alice.api().post(url("/members"), Map.of("userId", bob.userId().toString()));
        assertThat(alice.api().patch(url("/members/" + alice.userId()), Map.of("role", "MEMBER")).code()).isEqualTo("LAST_MANAGER");
        assertThat(alice.api().delete(url("/members/" + alice.userId())).code()).isEqualTo("LAST_MANAGER");
        assertThat(alice.api().patch(url("/members/" + bob.userId()), Map.of("role", "MANAGER")).status()).isEqualTo(204);
        assertThat(notes(bob)).contains(NotificationType.CHANNEL_MANAGER_GRANTED);
        assertThat(bob.api().patch(url("/members/" + alice.userId()), Map.of("role", "MEMBER")).status()).isEqualTo(204);
        assertThat(notes(alice)).contains(NotificationType.CHANNEL_MANAGER_REVOKED);
        assertThat(alice.api().post(url("/leave")).status()).isEqualTo(204);
    }

    @Test
    void removedMembersAreNotifiedAndLoseAccess() {
        alice.api().post(url("/members"), Map.of("userId", bob.userId().toString()));
        assertThat(alice.api().delete(url("/members/" + bob.userId())).status()).isEqualTo(204);
        assertThat(notes(bob)).contains(NotificationType.CHANNEL_MEMBER_REMOVED);
        assertThat(bob.api().get(url("/members")).status()).isEqualTo(404);
    }

    @Test
    void administratorsManageMembersOfChannelsTheyAreNotIn() {
        assertThat(admin.api().post(url("/members"), Map.of("userId", carol.userId().toString())).status()).isEqualTo(204);
        assertThat(admin.api().patch(url("/members/" + carol.userId()), Map.of("role", "MANAGER")).status()).isEqualTo(204);
        assertThat(admin.api().get(url("/members")).<Object>list("$.items")).hasSize(2);
    }
}
