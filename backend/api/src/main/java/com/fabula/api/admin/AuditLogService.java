package com.fabula.api.admin;

import com.fabula.api.admin.AdminDtos.*;
import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditTargetType;
import com.fabula.api.common.ApiException;
import com.fabula.api.message.MentionResolver;
import com.fabula.api.message.MessageDto;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Read-only audit log, 50 entries per page, newest first (FR-ADM-07). */
@Service
public class AuditLogService {
    public static final int PAGE_SIZE = 50;

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final MentionResolver mentionResolver;

    public AuditLogService(JdbcClient jdbc, ObjectMapper json, MentionResolver mentionResolver) {
        this.jdbc = jdbc;
        this.json = json;
        this.mentionResolver = mentionResolver;
    }

    public record Filter(Instant from, Instant to, UUID actorUserId, AuditAction action, UUID targetUserId) {}

    private static final String SELECT = """
            SELECT e.id, e.occurred_at, e.action, e.target_type, e.target_id, e.details::text AS details,
                   e.actor_user_id, au.display_name AS actor_name,
                   e.target_user_id, tu.display_name AS target_user_name,
                   CASE e.target_type
                       WHEN 'USER' THEN tu.display_name
                       WHEN 'CHANNEL' THEN COALESCE(tc.name, e.details->>'channelName')
                       WHEN 'INVITATION' THEN e.details->>'email'
                       WHEN 'MESSAGE' THEN 'Message in #' || COALESCE(mc.name, e.details->>'channelName')
                       WHEN 'WORKSPACE' THEN w.name
                   END AS target_label,
                   m.id AS message_id, m.body, m.deleted_at, m.author_user_id, mu.display_name AS author_name,
                   m.deleted_by_user_id, du.display_name AS deleted_by_name, m.channel_id, mc.name AS channel_name
            FROM audit_event e
            JOIN workspace w ON w.id = e.workspace_id
            LEFT JOIN app_user au ON au.id = e.actor_user_id
            LEFT JOIN app_user tu ON tu.id = e.target_user_id
            LEFT JOIN channel tc ON e.target_type = 'CHANNEL' AND tc.id = e.target_id
            LEFT JOIN message m ON e.action = 'MESSAGE_DELETED_BY_MODERATOR' AND m.id = e.target_id
            LEFT JOIN app_user mu ON mu.id = m.author_user_id
            LEFT JOIN app_user du ON du.id = m.deleted_by_user_id
            LEFT JOIN channel mc ON mc.id = m.channel_id
            """;

    public AuditPage page(UUID workspaceId, Filter f, UUID cursor) {
        StringBuilder where = new StringBuilder("WHERE e.workspace_id = :ws");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("ws", workspaceId);
        if (f.from() != null) { where.append(" AND e.occurred_at >= :from"); params.put("from", Timestamp.from(f.from())); }
        if (f.to() != null) { where.append(" AND e.occurred_at < :to"); params.put("to", Timestamp.from(f.to())); }
        if (f.actorUserId() != null) { where.append(" AND e.actor_user_id = :actor"); params.put("actor", f.actorUserId()); }
        if (f.action() != null) { where.append(" AND e.action = :action"); params.put("action", f.action().name()); }
        if (f.targetUserId() != null) { where.append(" AND e.target_user_id = :tuser"); params.put("tuser", f.targetUserId()); }
        if (cursor != null) {
            Timestamp at = jdbc.sql("SELECT occurred_at FROM audit_event WHERE id = :id AND workspace_id = :ws")
                    .param("id", cursor).param("ws", workspaceId).query(Timestamp.class).optional()
                    .orElseThrow(() -> ApiException.badRequest("BAD_REQUEST", "Invalid cursor"));
            where.append(" AND (e.occurred_at < :cat OR (e.occurred_at = :cat AND e.id < :cid))");
            params.put("cat", at);
            params.put("cid", cursor);
        }
        params.put("limit", PAGE_SIZE + 1);
        List<AuditEntry> rows = jdbc.sql(SELECT + where + " ORDER BY e.occurred_at DESC, e.id DESC LIMIT :limit")
                .params(params).query(this::map).list();
        boolean more = rows.size() > PAGE_SIZE;
        List<AuditEntry> items = withMentions(workspaceId, rows.subList(0, Math.min(rows.size(), PAGE_SIZE)));
        return new AuditPage(items, more ? items.getLast().id() : null);
    }

    /** Adds the mentioned users to each deleted message that still has its content. */
    private List<AuditEntry> withMentions(UUID workspaceId, List<AuditEntry> entries) {
        Map<UUID, MessageDto.Mention> resolved = mentionResolver.resolve(workspaceId, entries.stream()
                .map(AuditEntry::deletedMessage)
                .filter(d -> d != null && d.content() != null)
                .flatMap(d -> MentionResolver.parseMentions(d.content()).stream())
                .collect(Collectors.toSet()));
        return entries.stream().map(e -> {
            DeletedMessage d = e.deletedMessage();
            if (d == null || d.content() == null) return e;
            return new AuditEntry(e.id(), e.occurredAt(), e.action(), e.actor(), e.target(), e.targetUser(), e.details(),
                    new DeletedMessage(d.content(), d.author(), d.deletedBy(), d.channel(), d.deletedAt(),
                            MentionResolver.mentionsInOrder(resolved, MentionResolver.parseMentions(d.content()))));
        }).toList();
    }

    private static UserRef user(ResultSet rs, String id, String name) throws SQLException {
        UUID u = rs.getObject(id, UUID.class);
        return u == null ? null : new UserRef(u, rs.getString(name));
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private AuditEntry map(ResultSet rs, int row) throws SQLException {
        String details = rs.getString("details");
        DeletedMessage deleted = null;
        if (rs.getObject("message_id", UUID.class) != null) {
            UUID channelId = rs.getObject("channel_id", UUID.class);
            deleted = new DeletedMessage(rs.getString("body"), user(rs, "author_user_id", "author_name"),
                    user(rs, "deleted_by_user_id", "deleted_by_name"), new ChannelRef(channelId, rs.getString("channel_name")),
                    instant(rs, "deleted_at"), List.of());
        }
        return new AuditEntry(rs.getObject("id", UUID.class), instant(rs, "occurred_at"),
                AuditAction.valueOf(rs.getString("action")), user(rs, "actor_user_id", "actor_name"),
                new Target(AuditTargetType.valueOf(rs.getString("target_type")), rs.getObject("target_id", UUID.class),
                        rs.getString("target_label")),
                user(rs, "target_user_id", "target_user_name"),
                details == null ? null : json.readTree(details), deleted);
    }
}
