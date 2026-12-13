package com.fabula.api.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.TestData.Actor;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** FR-ADM-08, BR-07, FR-NOT-02 */
class CleanupJobTest extends IntegrationTest {
    @Autowired CleanupJob job;

    String send(Actor who, String ch, String body) {
        return who.api().post(who.ws("/channels/" + ch + "/messages"),
                Map.of("clientMessageId", UUID.randomUUID().toString(), "body", body)).str("$.id");
    }

    String body(String id) {
        return jdbc.sql("SELECT body FROM message WHERE id = ?").param(UUID.fromString(id)).query((rs, i) -> rs.getString(1)).list().getFirst();
    }

    void ago(String sql, int days, String id) {
        jdbc.sql(sql.replace("?days", "interval '" + days + " days'")).param(UUID.fromString(id)).update();
    }

    @Test
    void purgesContentOlderThanTheAuditPeriodOnly() {
        Actor admin = data.registerWorkspace(mvc);
        admin.api().put(admin.ws("/admin/settings"), Map.of("auditRetentionDays", 30));
        String ch = admin.api().post(admin.ws("/channels"), Map.of("name", "general", "visibility", "PUBLIC")).str("$.id");
        String old = send(admin, ch, "old deleted");
        String recent = send(admin, ch, "recent deleted");
        String kept = send(admin, ch, "not deleted");
        String edited = send(admin, ch, "first version");
        admin.api().patch(admin.ws("/channels/" + ch + "/messages/" + edited), Map.of("body", "second version"));
        admin.api().delete(admin.ws("/channels/" + ch + "/messages/" + old));
        admin.api().delete(admin.ws("/channels/" + ch + "/messages/" + recent));
        ago("UPDATE message SET deleted_at = now() - ?days WHERE id = ?", 31, old);
        ago("UPDATE message SET deleted_at = now() - ?days WHERE id = ?", 29, recent);
        ago("UPDATE message_revision SET replaced_at = now() - ?days WHERE message_id = ?", 31, edited);

        // A deleted channel's content goes too, after the audit period.
        String gone = admin.api().post(admin.ws("/channels"), Map.of("name", "gone", "visibility", "PUBLIC")).str("$.id");
        String inGone = send(admin, gone, "in a deleted channel");
        admin.api().delete(admin.ws("/channels/" + gone), Map.of("confirmName", "gone"));
        ago("UPDATE channel SET deleted_at = now() - ?days WHERE id = ?", 31, gone);

        var r = job.run();
        assertThat(r.messageBodiesPurged()).isEqualTo(2);
        assertThat(r.revisionsDeleted()).isEqualTo(1);
        assertThat(body(old)).isNull();
        assertThat(body(inGone)).isNull();
        assertThat(body(recent)).isEqualTo("recent deleted");
        assertThat(body(kept)).isEqualTo("not deleted");
        assertThat(body(edited)).isEqualTo("second version");
        // The audit log keeps the entry; the content is no longer available.
        assertThat(job.run().messageBodiesPurged()).isZero();
    }

    @Test
    void removesOldNotificationsAndEndedSessions() {
        Actor admin = data.registerWorkspace(mvc);
        Actor alice = data.addMember(mvc, admin.workspaceId(), "Alice");
        String ch = admin.api().post(admin.ws("/channels"), Map.of("name", "team", "visibility", "PRIVATE")).str("$.id");
        admin.api().post(admin.ws("/channels/" + ch + "/members"), Map.of("userId", alice.userId().toString()));
        admin.api().post(admin.ws("/channels/" + ch + "/archive"));
        jdbc.sql("UPDATE notification SET created_at = now() - interval '31 days' WHERE type = 'CHANNEL_MEMBER_ADDED'").update();
        jdbc.sql("UPDATE auth_session SET expires_at = now() - interval '2 days' WHERE user_id = ?").param(alice.userId()).update();

        var r = job.run();
        assertThat(r.notificationsDeleted()).isEqualTo(1);
        assertThat(r.sessionsDeleted()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT type FROM notification").query(String.class).list()).containsExactly("CHANNEL_ARCHIVED");
        assertThat(admin.api().get(admin.ws("/channels")).status()).isEqualTo(200);
    }
}
