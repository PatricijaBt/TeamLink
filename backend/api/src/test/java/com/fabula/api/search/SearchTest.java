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
    void snippetsAreTrimmedAroundTheMatch() {
        var s = SearchController.snippet("x".repeat(200) + "MATCH" + "y".repeat(200), "match");
        assertThat(s.text()).startsWith("…").endsWith("…");
        assertThat(s.text().substring(s.highlights().get(0).start(), s.highlights().get(0).start() + 5)).isEqualTo("MATCH");
    }
}
