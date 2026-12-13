package com.fabula.api.channel;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.auth.ClientType;
import com.fabula.api.realtime.Audience;
import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.RealtimeCapture;
import com.fabula.api.support.TestData.Actor;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** FR-NOT-01 */
class UnreadTest extends IntegrationTest {
    Actor admin, alice, bob;
    String channelId;
    RealtimeCapture cap;

    @BeforeEach
    void setUp() {
        admin = data.registerWorkspace(mvc);
        alice = data.addMember(mvc, admin.workspaceId(), "Alice");
        bob = data.addMember(mvc, admin.workspaceId(), "Bob");
        channelId = alice.api().post(alice.ws("/channels"), Map.of("name", "general", "visibility", "PUBLIC")).str("$.id");
        bob.api().post(url("/join"));
        cap = new RealtimeCapture(realtime);
    }

    @AfterEach
    void tearDown() {
        cap.close();
    }

    String url(String rest) {
        return admin.ws("/channels/" + channelId + rest);
    }

    String send(Actor who, String body) {
        return who.api().post(url("/messages"), Map.of("clientMessageId", UUID.randomUUID().toString(), "body", body)).str("$.id");
    }

    Api.Res sidebar(Actor who) {
        return who.api().get(who.ws("/channels"));
    }

    int unread(Actor who) {
        return sidebar(who).<Integer>json("$.channels[0].unreadCount");
    }

    @Test
    void countsUnreadMessagesExcludingOwnAndDeletedOnes() {
        send(alice, "a1");
        String m2 = send(alice, "a2");
        send(bob, "own message");
        send(alice, "a3");
        assertThat(unread(bob)).isEqualTo(3);
        assertThat(sidebar(bob).<Boolean>json("$.channels[0].hasUnread")).isTrue();
        assertThat(unread(alice)).isEqualTo(1); // Bob's message
        alice.api().delete(url("/messages/" + m2));
        assertThat(unread(bob)).isEqualTo(2);
    }

    @Test
    void markingReadResetsTheCountOnEveryDeviceAndNeverMovesBack() {
        String m1 = send(alice, "a1");
        String m2 = send(alice, "a2");
        Actor bobPhone = data.addMemberSession(mvc, bob, ClientType.IOS);
        Api.Res r = bob.api().post(url("/read"), Map.of("messageId", m2));
        assertThat(r.<Integer>json("$.unreadCount")).isZero();
        assertThat(r.<Boolean>json("$.hasUnread")).isFalse();
        assertThat(r.str("$.lastReadMessageId")).isEqualTo(m2);
        assertThat(unread(bobPhone)).isZero();
        assertThat(bobPhone.api().post(url("/read"), Map.of("messageId", m1)).str("$.lastReadMessageId")).isEqualTo(m2);
        send(alice, "a3");
        assertThat(unread(bob)).isEqualTo(1);
    }

    @Test
    void pushesChannelUnreadUpdatesToOtherMembers() {
        send(alice, "hello");
        var ev = cap.ofType("channel.unread");
        assertThat(ev).hasSize(1);
        assertThat(ev.get(0).audience()).isEqualTo(new Audience.Users(List.of(bob.userId())));
        assertThat(ev.get(0).event().payload()).isEqualTo(new UnreadService.UnreadState(UUID.fromString(channelId), 1, true));
    }

    @Test
    void onlyCountsMessagesAfterJoiningWhenNothingWasReadYet() {
        send(alice, "before carol");
        Actor carol = data.addMember(mvc, admin.workspaceId());
        carol.api().post(url("/join"));
        assertThat(unread(carol)).isZero();
        send(alice, "after carol");
        assertThat(unread(carol)).isEqualTo(1);
    }
}
