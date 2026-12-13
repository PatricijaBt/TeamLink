package com.fabula.api.search;

import com.fabula.api.auth.AuthContext;
import com.fabula.api.auth.CurrentUser;
import com.fabula.api.common.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

/** FR-MSG-07: global message search. */
@RestController
@Tag(name = "Search")
public class SearchController {
    public static final int PAGE_SIZE = 20;
    private static final int SNIPPET_RADIUS = 60;

    private final JdbcClient jdbc;

    public SearchController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Highlight(int start, int length) {}

    public record Snippet(String text, @Schema(description = "Character ranges in `text` to highlight") List<Highlight> highlights) {}

    public record Ref(UUID id, String name) {}

    public record AuthorRef(UUID id, String displayName, boolean deactivated) {}

    public record Result(UUID messageId, Ref channel, AuthorRef author, Instant createdAt, Snippet snippet) {}

    public record Results(List<Result> items, @Schema(description = "Pass as `cursor` for the next page; null on the last page") UUID nextCursor) {}

    /** A short snippet around the first match, plus the positions of every match inside it. */
    public static Snippet snippet(String body, String query) {
        String lower = body.toLowerCase(Locale.ROOT);
        String q = query.toLowerCase(Locale.ROOT);
        int first = Math.max(0, lower.indexOf(q));
        int start = Math.max(0, first - SNIPPET_RADIUS);
        int end = Math.min(body.length(), first + q.length() + SNIPPET_RADIUS);
        String text = (start > 0 ? "…" : "") + body.substring(start, end) + (end < body.length() ? "…" : "");
        List<Highlight> hs = new ArrayList<>();
        String hay = text.toLowerCase(Locale.ROOT);
        for (int i = hay.indexOf(q); i >= 0; i = hay.indexOf(q, i + q.length())) hs.add(new Highlight(i, q.length()));
        return new Snippet(text, hs);
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/search/messages")
    @Operation(summary = "Search messages in all my channels, newest first, 20 per page (FR-MSG-07)",
            description = "Case-insensitive; at least 2 characters. Archived channels are included, deleted messages never are. "
                    + "Open a result with GET .../channels/{channelId}/messages?around={messageId}.")
    public Results search(@PathVariable UUID workspaceId, @RequestParam String q, @RequestParam(required = false) UUID cursor) {
        AuthContext ctx = CurrentUser.get();
        String query = q.trim();
        if (query.codePointCount(0, query.length()) < 2) throw ApiException.validation("q", "Enter at least 2 characters");
        if (query.length() > 200) throw ApiException.validation("q", "The search text is too long");
        Long beforeSeq = cursor == null ? null : jdbc.sql("SELECT seq FROM message WHERE id = ?").param(cursor)
                .query(Long.class).optional().orElseThrow(() -> ApiException.badRequest("BAD_REQUEST", "Invalid cursor"));

        // Only channels the user is currently a member of (archived included, deleted excluded); never deleted messages.
        List<Object[]> rows = jdbc.sql("""
                SELECT m.id, m.channel_id, c.name, u.id, u.display_name, (wm.status = 'DEACTIVATED'), m.created_at, m.body
                FROM message m
                JOIN channel c ON c.id = m.channel_id
                JOIN channel_membership cm ON cm.channel_id = c.id AND cm.user_id = :userId
                JOIN app_user u ON u.id = m.author_user_id
                LEFT JOIN workspace_membership wm ON wm.user_id = u.id AND wm.workspace_id = c.workspace_id
                WHERE c.workspace_id = :workspaceId AND c.deleted_at IS NULL
                  AND m.deleted_at IS NULL AND m.body IS NOT NULL
                  AND lower(m.body) LIKE :pattern
                  AND (CAST(:beforeSeq AS BIGINT) IS NULL OR m.seq < CAST(:beforeSeq AS BIGINT))
                ORDER BY m.seq DESC
                LIMIT :limit""")
                .param("userId", ctx.userId())
                .param("workspaceId", ctx.workspaceId())
                .param("pattern", "%" + escapeLike(query.toLowerCase(Locale.ROOT)) + "%")
                .param("beforeSeq", beforeSeq)
                .param("limit", PAGE_SIZE + 1)
                .query((rs, i) -> new Object[] {
                    rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class),
                    rs.getString(5), rs.getBoolean(6), rs.getTimestamp(7), rs.getString(8)})
                .list();
        List<Result> items = rows.stream().limit(PAGE_SIZE).map(r -> new Result((UUID) r[0], new Ref((UUID) r[1], (String) r[2]),
                new AuthorRef((UUID) r[3], (String) r[4], (Boolean) r[5]), ((Timestamp) r[6]).toInstant(),
                snippet((String) r[7], query))).toList();
        return new Results(items, rows.size() > PAGE_SIZE ? items.getLast().messageId() : null);
    }
}
