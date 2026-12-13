package com.fabula.api.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.realtime.Audience;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.RealtimeCapture;
import com.fabula.api.support.TestData.Actor;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** FR-NOT-02 */
class NotificationTest extends IntegrationTest {
    @Autowired NotificationRepository notifications;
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

    Notification insert(Actor to, Instant at, String text) {
        Notification n = new Notification();
        n.setWorkspaceId(to.workspaceId());
        n.setRecipientUserId(to.userId());
        n.setType(NotificationType.CHANNEL_RENAMED);
        n.setText(text);
        n.setCreatedAt(at);
        return notifications.save(n);
    }

    @Test
    void channelEventCreatesAnEntryWithLinkAndRealtimePush() {
        String channelId = alice.api().post(alice.ws("/channels"), Map.of("name", "team", "visibility", "PRIVATE")).str("$.id");
        alice.api().post(alice.ws("/channels/" + channelId + "/members"), Map.of("userId", bob.userId().toString()));

        var page = bob.api().get(bob.ws("/notifications"));
        assertThat(page.status()).isEqualTo(200);
        assertThat(page.<Integer>json("$.unreadCount")).isEqualTo(1);
        assertThat(page.<String>list("$.items[*].type")).containsExactly("CHANNEL_MEMBER_ADDED");
        assertThat(page.str("$.items[0].channelId")).isEqualTo(channelId);
        assertThat(page.str("$.items[0].text")).isNotBlank();
        assertThat(page.<Object>json("$.items[0].readAt")).isNull();
        assertThat(page.<Object>json("$.nextCursor")).isNull();

        var pushed = cap.ofType("notification.created");
        assertThat(pushed).hasSize(1);
        assertThat(pushed.get(0).audience()).isEqualTo(new Audience.Users(List.of(bob.userId())));
        // Alice (the actor) gets nothing.
        assertThat(alice.api().get(alice.ws("/notifications")).<Integer>json("$.unreadCount")).isEqualTo(0);
    }

    @Test
    void showsLatest50AndOlderOnRequestButNothingOlderThan30Days() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        for (int i = 0; i < 55; i++) insert(bob, now.minusSeconds(i * 60L), "n" + i);
        insert(bob, now.minus(31, ChronoUnit.DAYS), "too old");
        insert(alice, now, "someone else's");

        var first = bob.api().get(bob.ws("/notifications"));
        List<String> texts = first.list("$.items[*].text");
        assertThat(texts).hasSize(50);
        assertThat(texts.get(0)).isEqualTo("n0");
        assertThat(texts.get(49)).isEqualTo("n49");
        assertThat(first.<Integer>json("$.unreadCount")).isEqualTo(55);

        var second = bob.api().get(bob.ws("/notifications?cursor=" + first.str("$.nextCursor")));
        assertThat(second.<String>list("$.items[*].text")).containsExactly("n50", "n51", "n52", "n53", "n54");
        assertThat(second.<Object>json("$.nextCursor")).isNull();
    }

    @Test
    void markOneAndAllAsReadAndOtherDevicesAreTold() {
        Instant now = Instant.now();
        Notification n1 = insert(bob, now, "one");
        insert(bob, now.minusSeconds(5), "two");
        insert(bob, now.minusSeconds(10), "three");

        assertThat(bob.api().post(bob.ws("/notifications/" + n1.getId() + "/read")).status()).isEqualTo(204);
        var page = bob.api().get(bob.ws("/notifications"));
        assertThat(page.<Integer>json("$.unreadCount")).isEqualTo(2);
        assertThat(page.<Object>json("$.items[0].readAt")).isNotNull();
        assertThat(cap.ofType("notification.read")).hasSize(1);
        assertThat(cap.ofType("notification.read").get(0).audience()).isEqualTo(new Audience.Users(List.of(bob.userId())));

        // Marking an already-read entry again sends nothing new.
        bob.api().post(bob.ws("/notifications/" + n1.getId() + "/read"));
        assertThat(cap.ofType("notification.read")).hasSize(1);

        assertThat(bob.api().post(bob.ws("/notifications/read-all")).status()).isEqualTo(204);
        assertThat(bob.api().get(bob.ws("/notifications")).<Integer>json("$.unreadCount")).isEqualTo(0);
        assertThat(cap.ofType("notification.read")).hasSize(2);
    }

    @Test
    void cannotReadSomeoneElsesNotification() {
        Notification n = insert(bob, Instant.now(), "private");
        assertThat(alice.api().post(alice.ws("/notifications/" + n.getId() + "/read")).code()).isEqualTo("NOTIFICATION_NOT_FOUND");
        assertThat(alice.api().get(alice.ws("/notifications?cursor=" + n.getId())).status()).isEqualTo(400);
    }
}
