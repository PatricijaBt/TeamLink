package com.fabula.api.search;

import com.fabula.api.auth.AuthContext;
import com.fabula.api.auth.CurrentUser;
import com.fabula.api.common.ApiException;
import com.fabula.api.message.MentionResolver;
import com.fabula.api.message.MessageDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

/** FR-MSG-07: global message search. */
@RestController
@Tag(name = "Search")
public class SearchController {
    public static final int PAGE_SIZE = 20;
    private static final int SNIPPET_RADIUS = 60;
    private static final int SCAN_BATCH = 200;

    private final JdbcClient jdbc;
    private final MentionResolver mentionResolver;

    public SearchController(JdbcClient jdbc, MentionResolver mentionResolver) {
        this.jdbc = jdbc;
        this.mentionResolver = mentionResolver;
    }

    public record Highlight(int start, int length) {}

    public record Snippet(String text, @Schema(description = "Character ranges in `text` to highlight") List<Highlight> highlights) {}

    public record Ref(UUID id, String name) {}

    public record AuthorRef(UUID id, String displayName, boolean deactivated) {}

    public record Result(UUID messageId, Ref channel, AuthorRef author, Instant createdAt, Snippet snippet) {}

    public record Results(List<Result> items, @Schema(description = "Pass as `cursor` for the next page; null on the last page") UUID nextCursor) {}

    /** A short snippet of the readable text around the first match, plus the positions of every match inside it. */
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

        // Matching uses the readable text (mention tokens replaced by names), so candidates are any text match or any
        // message with mentions, checked here in batches until one more result than a page is found.
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        List<Result> found = new ArrayList<>();
        Long scanBefore = beforeSeq;
        while (found.size() <= PAGE_SIZE) {
            List<Row> batch = candidates(ctx, escapeLike(lowerQuery), scanBefore);
            Map<UUID, MessageDto.Mention> mentioned = mentionResolver.resolve(ctx.workspaceId(),
                    batch.stream().flatMap(r -> MentionResolver.parseMentions(r.body()).stream()).collect(Collectors.toSet()));
            for (Row r : batch) {
                String text = MentionResolver.render(r.body(), mentioned);
                if (!text.toLowerCase(Locale.ROOT).contains(lowerQuery)) continue;
                found.add(new Result(r.messageId(), r.channel(), r.author(), r.createdAt(), snippet(text, query)));
                if (found.size() > PAGE_SIZE) break;
            }
            if (batch.size() < SCAN_BATCH) break;
            scanBefore = batch.getLast().seq();
        }
        List<Result> items = found.stream().limit(PAGE_SIZE).toList();
        return new Results(items, found.size() > PAGE_SIZE ? items.getLast().messageId() : null);
    }

    private record Row(long seq, UUID messageId, Ref channel, AuthorRef author, Instant createdAt, String body) {}

    /** Newest first: messages whose stored text matches, or that mention someone (their names may match). */
    private List<Row> candidates(AuthContext ctx, String likeQuery, Long beforeSeq) {
        // Only channels the user is currently a member of (archived included, deleted excluded); never deleted messages.
        return jdbc.sql("""
                SELECT m.seq, m.id, m.channel_id, c.name, u.id, u.display_name, (wm.status = 'DEACTIVATED'), m.created_at, m.body
                FROM message m
                JOIN channel c ON c.id = m.channel_id
                JOIN channel_membership cm ON cm.channel_id = c.id AND cm.user_id = :userId
                JOIN app_user u ON u.id = m.author_user_id
                LEFT JOIN workspace_membership wm ON wm.user_id = u.id AND wm.workspace_id = c.workspace_id
                WHERE c.workspace_id = :workspaceId AND c.deleted_at IS NULL
                  AND m.deleted_at IS NULL AND m.body IS NOT NULL
                  AND (lower(m.body) LIKE :pattern OR EXISTS (SELECT 1 FROM message_mention mm WHERE mm.message_id = m.id))
                  AND (CAST(:beforeSeq AS BIGINT) IS NULL OR m.seq < CAST(:beforeSeq AS BIGINT))
                ORDER BY m.seq DESC
                LIMIT :limit""")
                .param("userId", ctx.userId())
                .param("workspaceId", ctx.workspaceId())
                .param("pattern", "%" + likeQuery + "%")
                .param("beforeSeq", beforeSeq)
                .param("limit", SCAN_BATCH)
                .query((rs, i) -> new Row(rs.getLong(1), rs.getObject(2, UUID.class),
                        new Ref(rs.getObject(3, UUID.class), rs.getString(4)),
                        new AuthorRef(rs.getObject(5, UUID.class), rs.getString(6), rs.getBoolean(7)),
                        rs.getTimestamp(8).toInstant(), rs.getString(9)))
                .list();
    }
}
