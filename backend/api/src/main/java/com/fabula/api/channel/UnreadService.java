package com.fabula.api.channel;

import com.fabula.api.auth.AuthContext;
import com.fabula.api.common.ApiException;
import com.fabula.api.message.Message;
import com.fabula.api.message.MessageRepository;
import com.fabula.api.message.MessageService;
import com.fabula.api.realtime.Audience;
import com.fabula.api.realtime.RealtimeEvent;
import com.fabula.api.realtime.RealtimePublisher;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * FR-NOT-01: unread indicators. Counts are calculated from the server-stored read position; no counters
 * are persisted. Counted: messages after the last read message (or after joining, when nothing was read yet),
 * excluding the user's own and deleted messages.
 */
@Service
public class UnreadService implements MessageService.MessageListener {
    private static final String COUNT_SQL = """
            SELECT cm.channel_id, cm.user_id, COUNT(m.id) AS unread
            FROM channel_membership cm
            LEFT JOIN message lr ON lr.id = cm.last_read_message_id
            LEFT JOIN message m ON m.channel_id = cm.channel_id
              AND m.deleted_at IS NULL
              AND m.author_user_id <> cm.user_id
              AND (CASE WHEN lr.id IS NULL THEN m.created_at > cm.joined_at ELSE m.seq > lr.seq END)
            WHERE %s
            GROUP BY cm.channel_id, cm.user_id""";

    public record UnreadState(UUID channelId, int unreadCount, boolean hasUnread) {}

    public record ReadResult(UUID channelId, int unreadCount, boolean hasUnread, UUID lastReadMessageId) {}

    private final JdbcClient jdbc;
    private final ChannelAccessService access;
    private final ChannelMembershipRepository memberships;
    private final MessageRepository messages;
    private final RealtimePublisher realtime;

    public UnreadService(JdbcClient jdbc, ChannelAccessService access, ChannelMembershipRepository memberships,
            MessageRepository messages, RealtimePublisher realtime) {
        this.jdbc = jdbc;
        this.access = access;
        this.memberships = memberships;
        this.messages = messages;
        this.realtime = realtime;
    }

    /** Unread counts of one user for the given channels. */
    public Map<UUID, Integer> countsForUser(UUID userId, Collection<UUID> channelIds) {
        Map<UUID, Integer> result = new HashMap<>();
        if (channelIds.isEmpty()) return result;
        jdbc.sql(COUNT_SQL.formatted("cm.user_id = :userId AND cm.channel_id IN (:ids)"))
                .param("userId", userId).param("ids", List.copyOf(channelIds))
                .query((rs, i) -> result.put(rs.getObject(1, UUID.class), rs.getInt(3))).list();
        return result;
    }

    /** Pushes the current unread state of a channel to each member (all their devices). */
    public void publishForMembers(UUID workspaceId, UUID channelId, UUID exceptUserId) {
        jdbc.sql(COUNT_SQL.formatted("cm.channel_id = :channelId")).param("channelId", channelId)
                .query((rs, i) -> new Object[] {rs.getObject(2, UUID.class), rs.getInt(3)}).list()
                .forEach(r -> {
                    UUID userId = (UUID) r[0];
                    int n = (Integer) r[1];
                    if (userId.equals(exceptUserId)) return;
                    realtime.publish(RealtimeEvent.of("channel.unread", workspaceId, channelId, new UnreadState(channelId, n, n > 0)),
                            new Audience.Users(List.of(userId)));
                });
    }

    @Override
    public void onCreated(UUID workspaceId, Message m) {
        publishForMembers(workspaceId, m.getChannelId(), m.getAuthorUserId());
    }

    @Override
    public void onDeleted(UUID workspaceId, Message m) {
        publishForMembers(workspaceId, m.getChannelId(), m.getAuthorUserId());
    }

    /** Stores the read position; it only moves forward, so devices never undo each other. */
    @Transactional
    public ReadResult markRead(AuthContext ctx, UUID channelId, UUID messageId) {
        ChannelAccess a = access.access(ctx, channelId);
        if (!a.member()) throw ApiException.forbidden("NOT_CHANNEL_MEMBER", "Only channel members have a read position");
        Message msg = messages.findByIdAndChannelId(messageId, channelId)
                .orElseThrow(() -> ApiException.notFound("MESSAGE_NOT_FOUND", "Message not found"));
        ChannelMembership m = a.membership();
        boolean forward = m.getLastReadMessageId() == null
                || messages.findById(m.getLastReadMessageId()).map(cur -> cur.getSeq() < msg.getSeq()).orElse(true);
        if (forward) {
            m.setLastReadMessageId(msg.getId());
            m.setLastReadAt(Instant.now());
            memberships.saveAndFlush(m);
        }
        int n = countsForUser(ctx.userId(), List.of(channelId)).getOrDefault(channelId, 0);
        realtime.publish(RealtimeEvent.of("channel.unread", ctx.workspaceId(), channelId, new UnreadState(channelId, n, n > 0)),
                new Audience.Users(List.of(ctx.userId())));
        return new ReadResult(channelId, n, n > 0, m.getLastReadMessageId());
    }
}
