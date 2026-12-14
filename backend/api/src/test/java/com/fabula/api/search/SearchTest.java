package com.fabula.api.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.TestData.Actor;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** FR-MSG-07 */
class SearchTest extends IntegrationTest {
    Actor admin, alice, bob;

    @BeforeEach
    void setUp() {
        admin = data.registerWorkspace(mvc);
        alice = data.addMember(mvc, admin.workspaceId(), "Alice");
        bob = data.addMember(mvc, admin.workspaceId(), "Bob");
    }

    String channel(Actor who, String name, String visibility) {
        return who.api().post(who.ws("/channels"), Map.of("name", name, "visibility", visibility)).str("$.id");
    }

    String send(Actor who, String channelId, String body) {
        return who.api().post(who.ws("/channels/" + channelId + "/messages"),
                Map.of("clientMessageId", UUID.randomUUID().toString(), "body", body)).str("$.id");
    }

    Api.Res search(Actor who, String q, String cursor) {
        return who.api().get(who.ws("/search/messages?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8).replace("+", "%20")
                + (cursor != null ? "&cursor=" + cursor : "")));
    }

    @Test
    void findsCaseInsensitiveMatchesInMyChannelsOnlyNewestFirst() {
        String mine = channel(alice, "mine", "PUBLIC");
        String theirs = channel(bob, "theirs", "PRIVATE");
        send(alice, mine, "The Budget is ready");
        send(alice, mine, "budget v2");
        send(bob, theirs, "secret budget");
        Api.Res r = search(alice, "BUDGET", null);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.<String>list("$.items[*].snippet.text")).containsExactly("budget v2", "The Budget is ready");
        assertThat(r.str("$.items[0].channel.name")).isEqualTo("mine");
        assertThat(r.str("$.items[0].author.displayName")).isEqualTo("Alice");
        assertThat(r.<Integer>json("$.items[1].snippet.highlights[0].start")).isEqualTo(4);
        assertThat(r.<Integer>json("$.items[1].snippet.highlights[0].length")).isEqualTo(6);
    }

    @Test
    void includesArchivedChannelsExcludesDeletedMessagesDeletedChannelsAndLeftChannels() {
        String arch = channel(alice, "arch", "PUBLIC");
        String gone = channel(alice, "gone", "PUBLIC");
        String left = channel(bob, "left", "PUBLIC");
        alice.api().post(alice.ws("/channels/" + left + "/join"));
        send(alice, arch, "needle archived");
        String del = send(alice, arch, "needle deleted");
        send(alice, gone, "needle in deleted channel");
        send(bob, left, "needle left");
        alice.api().post(alice.ws("/channels/" + arch + "/archive"));
        alice.api().delete(alice.ws("/channels/" + arch + "/messages/" + del));
        alice.api().delete(alice.ws("/channels/" + gone), Map.of("confirmName", "gone"));
        alice.api().post(alice.ws("/channels/" + left + "/leave"));
        assertThat(search(alice, "needle", null).<String>list("$.items[*].snippet.text")).containsExactly("needle archived");
    }

    @Test
    void pages20AtATime() {
        String c = channel(alice, "c", "PUBLIC");
        for (int i = 0; i < 25; i++) send(alice, c, "item " + i);
        Api.Res p1 = search(alice, "item", null);
        assertThat(p1.<Object>list("$.items")).hasSize(20);
        assertThat(p1.str("$.items[0].snippet.text")).isEqualTo("item 24");
        Api.Res p2 = search(alice, "item", p1.str("$.nextCursor"));
        assertThat(p2.<Object>list("$.items")).hasSize(5);
        assertThat(p2.str("$.nextCursor")).isNull();
    }

    @Test
    void rejectsQueriesShorterThan2CharactersAndTreatsWildcardsLiterally() {
        assertThat(search(alice, "a", null).status()).isEqualTo(422);
        assertThat(search(alice, " a ", null).status()).isEqualTo(422);
        String c = channel(alice, "c", "PUBLIC");
        send(alice, c, "100% done");
        send(alice, c, "100 done");
        assertThat(search(alice, "0%", null).<Object>list("$.items")).hasSize(1);
    }

    @Test
    void snippetsShowMentionedNamesAndMatchThem() {
        String c = channel(alice, "c", "PUBLIC");
        bob.api().post(bob.ws("/channels/" + c + "/join"));
        send(alice, c, "Ask <@" + bob.userId() + "> about the budget");
        Api.Res byName = search(alice, "@bob about", null);
        assertThat(byName.<String>list("$.items[*].snippet.text")).containsExactly("Ask @Bob about the budget");
        assertThat(byName.<Integer>json("$.items[0].snippet.highlights[0].start")).isEqualTo(4);
        assertThat(byName.<Integer>json("$.items[0].snippet.highlights[0].length")).isEqualTo(10);
        Api.Res byWord = search(alice, "budget", null);
        assertThat(byWord.<String>list("$.items[*].snippet.text")).containsExactly("Ask @Bob about the budget");
        assertThat(byWord.<Integer>json("$.items[0].snippet.highlights[0].start")).isEqualTo(19);
    }

    @Test
    void rawMentionTokensAreNeitherMatchedNorCutInHalf() {
        String c = channel(alice, "c", "PUBLIC");
        bob.api().post(bob.ws("/channels/" + c + "/join"));
        send(alice, c, "x".repeat(50) + " <@" + bob.userId() + "> " + "needle" + " <@" + bob.userId() + "> " + "y".repeat(50));
        assertThat(search(alice, "<@" + bob.userId(), null).<Object>list("$.items")).isEmpty();
        assertThat(search(alice, bob.userId().toString().substring(0, 8), null).<Object>list("$.items")).isEmpty();
        String text = search(alice, "needle", null).str("$.items[0].snippet.text");
        assertThat(text).doesNotContain("<@").doesNotContain(bob.userId().toString().substring(0, 4))
                .contains("@Bob needle @Bob");
    }

    @Test
    void mentionedNamesArePagedLikeOtherMatches() {
        String c = channel(alice, "c", "PUBLIC");
        bob.api().post(bob.ws("/channels/" + c + "/join"));
        for (int i = 0; i < 25; i++) send(alice, c, "ping <@" + bob.userId() + "> " + i);
        for (int i = 0; i < 30; i++) send(alice, c, "other <@" + bob.userId() + ">");
        Api.Res p1 = search(alice, "ping @bob", null);
        assertThat(p1.<Object>list("$.items")).hasSize(20);
        assertThat(p1.str("$.items[0].snippet.text")).isEqualTo("ping @Bob 24");
        Api.Res p2 = search(alice, "ping @bob", p1.str("$.nextCursor"));
        assertThat(p2.<Object>list("$.items")).hasSize(5);
        assertThat(p2.str("$.nextCursor")).isNull();
    }

    @Test
    void snippetsAreTrimmedAroundTheMatch() {
        var s = SearchController.snippet("x".repeat(200) + "MATCH" + "y".repeat(200), "match");
        assertThat(s.text()).startsWith("…").endsWith("…");
        assertThat(s.text().substring(s.highlights().get(0).start(), s.highlights().get(0).start() + 5)).isEqualTo("MATCH");
    }
}
