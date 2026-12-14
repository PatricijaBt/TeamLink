package com.fabula.api.message;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditEvent;
import com.fabula.api.audit.AuditEventRepository;
import com.fabula.api.realtime.Audience;
import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.RealtimeCapture;
import com.fabula.api.support.TestData.Actor;
import com.fabula.api.workspace.MembershipStatus;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MessageTest extends IntegrationTest {
    @Autowired MessageRepository messages;
    @Autowired MessageRevisionRepository revisions;
    @Autowired MessageMentionRepository mentions;
    @Autowired AuditEventRepository audit;
    @Autowired WorkspaceMembershipRepository workspaceMemberships;

    Actor admin, alice, bob, carol;
    String channelId;
    RealtimeCapture cap;

    @BeforeEach
    void setUp() {
        admin = data.registerWorkspace(mvc);
        alice = data.addMember(mvc, admin.workspaceId(), "Alice");
        bob = data.addMember(mvc, admin.workspaceId(), "Bob");
        carol = data.addMember(mvc, admin.workspaceId(), "Carol");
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

    Api.Res send(Actor who, String body, UUID clientId) {
        return who.api().post(url("/messages"), Map.of("clientMessageId", clientId.toString(), "body", body));
    }

    Api.Res send(Actor who, String body) {
        return send(who, body, UUID.randomUUID());
    }

    MessageDto eventMessage(String type, int index) {
        return ((MessageService.MessagePayload) cap.ofType(type).get(index).event().payload()).message();
    }

    String sendId(Actor who, String body) {
        Api.Res r = send(who, body);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.str("$.id");
    }

    @Nested
    class Send { // FR-MSG-01, FR-MSG-02, BR-06
        @Test
        void membersSendAndTheMessageIsPushedToTheChannel() {
            Api.Res r = send(alice, "Hello\nworld");
            assertThat(r.status()).isEqualTo(201);
            assertThat(r.str("$.body")).isEqualTo("Hello\nworld");
            assertThat(r.str("$.author.displayName")).isEqualTo("Alice");
            assertThat(r.<Boolean>json("$.author.deactivated")).isFalse();
            assertThat(r.<Boolean>json("$.isEdited")).isFalse();
            var ev = cap.ofType("message.created");
            assertThat(ev).hasSize(1);
            assertThat(ev.get(0).audience()).isEqualTo(new Audience.Channel(UUID.fromString(channelId)));
            assertThat(ev.get(0).event().workspaceId()).isEqualTo(admin.workspaceId());
        }

        @Test
        void aRetriedSendIsStoredOnlyOnce() {
            UUID id = UUID.randomUUID();
            Api.Res a = send(alice, "once", id);
            Api.Res b = send(alice, "once", id);
            assertThat(a.status()).isEqualTo(201);
            assertThat(b.status()).isEqualTo(200);
            assertThat(b.str("$.id")).isEqualTo(a.str("$.id"));
            assertThat(messages.count()).isEqualTo(1);
            assertThat(cap.ofType("message.created")).hasSize(1);
        }

        @Test
        void rejectsEmptyWhitespaceOnlyAndTooLongMessages() {
            for (String body : List.of("", "   \n ")) {
                Api.Res r = send(alice, body);
                assertThat(r.status()).isEqualTo(422);
                assertThat(r.str("$.fieldErrors[0].field")).isEqualTo("body");
            }
            assertThat(send(alice, "x".repeat(4001)).status()).isEqualTo(422);
            assertThat(send(alice, "😀".repeat(4000)).status()).isEqualTo(201); // 4000 Unicode characters
        }

        @Test
        void nonMembersAndGhostAdministratorsCannotSend() {
            assertThat(send(carol, "hi").code()).isEqualTo("NOT_CHANNEL_MEMBER");
            assertThat(send(admin, "hi").code()).isEqualTo("NOT_CHANNEL_MEMBER");
        }

        @Test
        void archivedChannelsRejectSending() {
            alice.api().post(url("/archive"));
            Api.Res r = send(alice, "hi");
            assertThat(r.status()).isEqualTo(409);
            assertThat(r.code()).isEqualTo("CHANNEL_ARCHIVED");
        }
    }

    @Nested
    class History { // FR-MSG-03, BR-04, BR-15
        @Test
        void pagesThrough50AtATimeOldestFirstWithinAPage() {
            for (int i = 1; i <= 120; i++) sendId(alice, "m" + i);
            Api.Res p1 = bob.api().get(url("/messages"));
            assertThat(p1.<Object>list("$.items")).hasSize(50);
            assertThat(p1.str("$.items[0].body")).isEqualTo("m71");
            assertThat(p1.str("$.items[49].body")).isEqualTo("m120");
            assertThat(p1.<Boolean>json("$.hasMoreBefore")).isTrue();
            Api.Res p2 = bob.api().get(url("/messages?before=" + p1.str("$.items[0].id")));
            assertThat(p2.str("$.items[0].body")).isEqualTo("m21");
            Api.Res p3 = bob.api().get(url("/messages?before=" + p2.str("$.items[0].id")));
            assertThat(p3.<Object>list("$.items")).hasSize(20);
            assertThat(p3.<Boolean>json("$.hasMoreBefore")).isFalse();

            Api.Res after = bob.api().get(url("/messages?after=" + p1.str("$.items[45].id")));
            assertThat(after.<String>list("$.items[*].body")).containsExactly("m117", "m118", "m119", "m120");
            assertThat(after.<Boolean>json("$.hasMoreAfter")).isFalse();

            Api.Res around = bob.api().get(url("/messages?limit=10&around=" + p2.str("$.items[10].id")));
            assertThat(around.<String>list("$.items[*].body"))
                    .containsExactly("m26", "m27", "m28", "m29", "m30", "m31", "m32", "m33", "m34", "m35");
        }

        @Test
        void onlyMembersAndGhostAdministratorsCanReadHistory() {
            sendId(alice, "secret");
            Api.Res r = carol.api().get(url("/messages"));
            assertThat(r.status()).isEqualTo(403);
            assertThat(r.code()).isEqualTo("NOT_CHANNEL_MEMBER");
            assertThat(admin.api().get(url("/messages")).<Object>list("$.items")).hasSize(1);
            carol.api().post(url("/join")); // joining a public channel grants the full history
            assertThat(carol.api().get(url("/messages")).<Object>list("$.items")).hasSize(1);
        }
    }

    @Nested
    class Edit { // FR-MSG-04
        @Test
        void authorsEditTheirMessagesAndTheRevisionIsStored() {
            String id = sendId(alice, "v1");
            Api.Res r = alice.api().patch(url("/messages/" + id), Map.of("body", "v2"));
            assertThat(r.status()).isEqualTo(200);
            assertThat(r.str("$.body")).isEqualTo("v2");
            assertThat(r.<Boolean>json("$.isEdited")).isTrue();
            assertThat(r.str("$.editedAt")).isNotNull();
            assertThat(revisions.findByMessageId(UUID.fromString(id))).extracting(MessageRevision::getBody).containsExactly("v1");
            assertThat(cap.ofType("message.updated")).hasSize(1);
        }

        @Test
        void nobodyEditsOthersMessagesDeletedMessagesOrInArchivedChannels() {
            String id = sendId(alice, "mine");
            assertThat(bob.api().patch(url("/messages/" + id), Map.of("body", "x")).status()).isEqualTo(403);
            assertThat(admin.api().patch(url("/messages/" + id), Map.of("body", "x")).status()).isEqualTo(403);
            alice.api().post(url("/archive"));
            assertThat(alice.api().patch(url("/messages/" + id), Map.of("body", "x")).code()).isEqualTo("CHANNEL_ARCHIVED");
            alice.api().post(url("/restore"));
            alice.api().delete(url("/messages/" + id));
            assertThat(alice.api().patch(url("/messages/" + id), Map.of("body", "x")).code()).isEqualTo("MESSAGE_DELETED");
        }
    }

    @Nested
    class Delete { // FR-MSG-05, BR-07
        @Test
        void authorsDeleteTheirOwnAndTheTextIsNeverReturnedAgain() {
            String id = sendId(bob, "oops");
            assertThat(carol.api().delete(url("/messages/" + id)).status()).isEqualTo(403);
            assertThat(bob.api().delete(url("/messages/" + id)).status()).isEqualTo(204);
            Api.Res list = alice.api().get(url("/messages"));
            assertThat(list.str("$.items[0].id")).isEqualTo(id);
            assertThat(list.<Boolean>json("$.items[0].isDeleted")).isTrue();
            assertThat(list.str("$.items[0].body")).isNull();
            assertThat(cap.ofType("message.deleted").get(0).event().payload().toString()).doesNotContain("oops");
            assertThat(messages.findById(UUID.fromString(id)).orElseThrow().getBody()).isEqualTo("oops"); // kept for the audit period
            assertThat(audit.count()).isZero(); // self-deletion is not a moderator action
        }

        @Test
        void managersAndAdminsDeleteAnyMessageAndModeratorDeletionsAreAudited() {
            String m1 = sendId(bob, "bad 1");
            String m2 = sendId(bob, "bad 2");
            assertThat(alice.api().delete(url("/messages/" + m1)).status()).isEqualTo(204);
            assertThat(admin.api().delete(url("/messages/" + m2)).status()).isEqualTo(204);
            List<AuditEvent> events = audit.findAll();
            assertThat(events).extracting(AuditEvent::getAction).containsOnly(AuditAction.MESSAGE_DELETED_BY_MODERATOR).hasSize(2);
            assertThat(events.get(0).getTargetUserId()).isEqualTo(bob.userId());
        }

        @Test
        void regularMembersCannotDeleteOthersMessages() {
            String id = sendId(alice, "x");
            assertThat(bob.api().delete(url("/messages/" + id)).code()).isEqualTo("NOT_MESSAGE_AUTHOR");
        }

        @Test
        void aDeletedPinnedMessageIsUnpinned() {
            String id = sendId(bob, "pin me");
            alice.api().put(url("/messages/" + id + "/pin"));
            bob.api().delete(url("/messages/" + id));
            assertThat(alice.api().get(url("/pins")).<Object>list("$.items")).isEmpty();
        }
    }

    @Nested
    class Pins { // FR-MSG-06, BR-14
        @Test
        void managersPinAndUnpinMembersSeeThePinnedList() {
            String id = sendId(bob, "important");
            assertThat(bob.api().put(url("/messages/" + id + "/pin")).status()).isEqualTo(403);
            assertThat(alice.api().put(url("/messages/" + id + "/pin")).str("$.pinnedAt")).isNotNull();
            assertThat(bob.api().get(url("/pins")).<String>list("$.items[*].id")).containsExactly(id);
            alice.api().delete(url("/messages/" + id + "/pin"));
            assertThat(bob.api().get(url("/pins")).<Object>list("$.items")).isEmpty();
            assertThat(cap.ofType("message.updated")).hasSize(2);
        }

        @Test
        void atMost50PinnedMessagesAndNoPinningInArchivedChannels() {
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < 51; i++) ids.add(sendId(alice, "p" + i));
            for (int i = 0; i < 50; i++) alice.api().put(url("/messages/" + ids.get(i) + "/pin"));
            assertThat(alice.api().put(url("/messages/" + ids.get(50) + "/pin")).code()).isEqualTo("PIN_LIMIT_REACHED");
            alice.api().post(url("/archive"));
            assertThat(alice.api().delete(url("/messages/" + ids.get(0) + "/pin")).code()).isEqualTo("CHANNEL_ARCHIVED");
        }
    }

    @Nested
    class Mentions { // FR-MSG-08
        @Test
        void storesMentionsOfChannelMembers() {
            Api.Res r = send(alice, "Hi <@" + bob.userId() + ">!");
            assertThat(r.<String>list("$.mentionedUserIds")).containsExactly(bob.userId().toString());
            assertThat(mentions.count()).isEqualTo(1);
        }

        @Test
        void sentMessagesAndTheCreatedEventCarryResolvedMentions() {
            Api.Res r = send(alice, "Hi <@" + bob.userId() + ">!");
            assertThat(r.<String>list("$.mentions[*].id")).containsExactly(bob.userId().toString());
            assertThat(r.<String>list("$.mentions[*].displayName")).containsExactly("Bob");
            assertThat(r.<Boolean>list("$.mentions[*].deactivated")).containsExactly(false);
            assertThat(eventMessage("message.created", 0).mentions())
                    .containsExactly(new MessageDto.Mention(bob.userId(), "Bob", false));
        }

        @Test
        void historyEditsAndPinsShowDeactivatedMentionedUsers() {
            String id = sendId(alice, "Hi <@" + bob.userId() + ">");
            var m = workspaceMemberships.findByWorkspaceIdAndUserId(admin.workspaceId(), bob.userId()).orElseThrow();
            m.setStatus(MembershipStatus.DEACTIVATED);
            workspaceMemberships.save(m);
            assertThat(alice.api().get(url("/messages")).<Boolean>list("$.items[0].mentions[*].deactivated")).containsExactly(true);
            Api.Res edited = alice.api().patch(url("/messages/" + id), Map.of("body", "Bye <@" + bob.userId() + ">"));
            assertThat(edited.<String>list("$.mentions[*].displayName")).containsExactly("Bob");
            assertThat(eventMessage("message.updated", 0).mentions())
                    .containsExactly(new MessageDto.Mention(bob.userId(), "Bob", true));
            alice.api().put(url("/messages/" + id + "/pin"));
            assertThat(alice.api().get(url("/pins")).<String>list("$.items[0].mentions[*].id")).containsExactly(bob.userId().toString());
            assertThat(alice.api().get(url("/messages/" + id)).<String>list("$.mentions[*].id")).containsExactly(bob.userId().toString());
        }

        @Test
        void deletedMessagesHaveNoMentions() {
            String id = sendId(alice, "Hi <@" + bob.userId() + ">");
            alice.api().delete(url("/messages/" + id));
            assertThat(alice.api().get(url("/messages/" + id)).<Object>list("$.mentions")).isEmpty();
            assertThat(eventMessage("message.deleted", 0).mentions()).isEmpty();
        }

        @Test
        void rejectsMentionsOfNonMembers() {
            assertThat(send(alice, "Hi <@" + carol.userId() + ">").status()).isEqualTo(422);
        }
    }

    @Test
    void pastMessagesShowTheAuthorAsDeactivated() {
        sendId(bob, "before");
        var m = workspaceMemberships.findByWorkspaceIdAndUserId(admin.workspaceId(), bob.userId()).orElseThrow();
        m.setStatus(MembershipStatus.DEACTIVATED);
        workspaceMemberships.save(m);
        Api.Res list = alice.api().get(url("/messages"));
        assertThat(list.str("$.items[0].author.displayName")).isEqualTo("Bob");
        assertThat(list.<Boolean>json("$.items[0].author.deactivated")).isTrue();
    }
}
