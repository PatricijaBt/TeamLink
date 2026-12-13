package com.fabula.api.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Daily cleanup (FR-ADM-08, BR-07, FR-NOT-02):
 * <ul>
 *   <li>deleted message content, and the content of deleted channels, is permanently removed once
 *       older than the workspace audit period;</li>
 *   <li>previous versions of edited messages are removed after the audit period;</li>
 *   <li>notifications older than 30 days are removed;</li>
 *   <li>sessions that expired or were revoked more than a day ago are removed.</li>
 * </ul>
 * Runs every day at 03:00 UTC by default ({@code CLEANUP_CRON}).
 */
@Component
public class CleanupJob {
    private static final Logger log = LoggerFactory.getLogger(CleanupJob.class);

    /** Audit period cut-off of the workspace that owns channel {@code c}. */
    private static final String CUTOFF =
            "now() - make_interval(days => COALESCE(s.audit_retention_days, 90))";

    public record Result(int messageBodiesPurged, int revisionsDeleted, int notificationsDeleted, int sessionsDeleted) {}

    private final JdbcClient jdbc;

    public CleanupJob(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(cron = "${fabula.cleanup-cron:0 0 3 * * *}", zone = "UTC")
    public void scheduled() {
        Result r = run();
        log.info("Cleanup finished: {}", r);
    }

    @Transactional
    public Result run() {
        int bodies = jdbc.sql("""
                UPDATE message m SET body = NULL
                FROM channel c LEFT JOIN workspace_settings s ON s.workspace_id = c.workspace_id
                WHERE m.channel_id = c.id AND m.body IS NOT NULL
                  AND ((m.deleted_at IS NOT NULL AND m.deleted_at < %1$s)
                    OR (c.deleted_at IS NOT NULL AND c.deleted_at < %1$s))""".formatted(CUTOFF)).update();
        int revisions = jdbc.sql("""
                DELETE FROM message_revision r
                USING message m, channel c LEFT JOIN workspace_settings s ON s.workspace_id = c.workspace_id
                WHERE r.message_id = m.id AND m.channel_id = c.id
                  AND (r.replaced_at < %1$s
                    OR (m.deleted_at IS NOT NULL AND m.deleted_at < %1$s)
                    OR (c.deleted_at IS NOT NULL AND c.deleted_at < %1$s))""".formatted(CUTOFF)).update();
        int notifications = jdbc.sql("DELETE FROM notification WHERE created_at < now() - interval '30 days'").update();
        int sessions = jdbc.sql("""
                DELETE FROM auth_session
                WHERE expires_at < now() - interval '1 day' OR revoked_at < now() - interval '1 day'""").update();
        return new Result(bodies, revisions, notifications, sessions);
    }
}
