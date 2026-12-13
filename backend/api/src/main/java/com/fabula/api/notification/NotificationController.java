package com.fabula.api.notification;

import com.fabula.api.auth.AuthContext;
import com.fabula.api.auth.CurrentUser;
import com.fabula.api.common.ApiException;
import com.fabula.api.realtime.Audience;
import com.fabula.api.realtime.RealtimeEvent;
import com.fabula.api.realtime.RealtimePublisher;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Notification center (FR-NOT-02). */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/notifications")
@Tag(name = "Notifications")
public class NotificationController {
    public static final int PAGE_SIZE = 50;
    /** Entries older than this are not shown and are removed by the cleanup job. */
    public static final Duration RETENTION = Duration.ofDays(30);

    private final NotificationRepository notifications;
    private final RealtimePublisher realtime;

    public NotificationController(NotificationRepository notifications, RealtimePublisher realtime) {
        this.notifications = notifications;
        this.realtime = realtime;
    }

    public record NotificationPage(
            List<NotificationDto> items,
            @Schema(description = "Unread entries in total (the bell counter)") long unreadCount,
            @Schema(description = "Pass as `cursor` to load older entries; null when there are no more") UUID nextCursor) {}

    public record ReadEvent(List<UUID> notificationIds, Instant readAt) {}

    static Instant since() {
        return Instant.now().minus(RETENTION);
    }

    @GetMapping
    @Operation(summary = "List my notifications, newest first, 50 per page",
            description = "Only entries from the last 30 days. Use nextCursor to load older entries.")
    public NotificationPage list(@PathVariable UUID workspaceId, @RequestParam(required = false) UUID cursor) {
        AuthContext ctx = CurrentUser.get();
        Instant beforeAt = null;
        UUID beforeId = null;
        if (cursor != null) {
            Notification c = notifications.findByIdAndWorkspaceIdAndRecipientUserId(cursor, ctx.workspaceId(), ctx.userId())
                    .orElseThrow(() -> ApiException.badRequest("BAD_REQUEST", "Invalid cursor"));
            beforeAt = c.getCreatedAt();
            beforeId = c.getId();
        }
        List<Notification> rows = notifications.page(ctx.workspaceId(), ctx.userId(), since(), beforeAt, beforeId,
                Limit.of(PAGE_SIZE + 1));
        boolean more = rows.size() > PAGE_SIZE;
        List<NotificationDto> items = rows.stream().limit(PAGE_SIZE).map(NotificationDto::of).toList();
        long unread = notifications.countByWorkspaceIdAndRecipientUserIdAndReadAtIsNullAndCreatedAtGreaterThanEqual(
                ctx.workspaceId(), ctx.userId(), since());
        return new NotificationPage(items, unread, more ? items.getLast().id() : null);
    }

    @PostMapping("/{notificationId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Mark one notification as read", description = "Other devices receive notification.read.")
    @Transactional
    public void read(@PathVariable UUID workspaceId, @PathVariable UUID notificationId) {
        AuthContext ctx = CurrentUser.get();
        notifications.findByIdAndWorkspaceIdAndRecipientUserId(notificationId, ctx.workspaceId(), ctx.userId())
                .orElseThrow(() -> ApiException.notFound("NOTIFICATION_NOT_FOUND", "Notification not found"));
        markRead(ctx, List.of(notificationId));
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Mark all my notifications as read", description = "Other devices receive notification.read.")
    @Transactional
    public void readAll(@PathVariable UUID workspaceId) {
        AuthContext ctx = CurrentUser.get();
        markRead(ctx, notifications.unreadIds(ctx.workspaceId(), ctx.userId()));
    }

    private void markRead(AuthContext ctx, List<UUID> ids) {
        if (ids.isEmpty()) return;
        Instant at = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (notifications.markRead(ctx.workspaceId(), ctx.userId(), ids, at) == 0) return;
        realtime.publish(RealtimeEvent.of("notification.read", ctx.workspaceId(), null, new ReadEvent(ids, at)),
                new Audience.Users(List.of(ctx.userId())));
    }
}
