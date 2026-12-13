package com.fabula.api.message;

import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditLog;
import com.fabula.api.audit.AuditTargetType;
import com.fabula.api.auth.AuthContext;
import com.fabula.api.channel.ChannelAccess;
import com.fabula.api.channel.ChannelAccessService;
import com.fabula.api.channel.ChannelMembershipRepository;
import com.fabula.api.common.ApiException;
import com.fabula.api.message.MessageDtos.MessageList;
import com.fabula.api.message.MessageDtos.MessagePage;
import com.fabula.api.realtime.Audience;
import com.fabula.api.realtime.RealtimeEvent;
import com.fabula.api.realtime.RealtimePublisher;
import com.fabula.api.user.User;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.MembershipStatus;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import com.fabula.api.workspace.WorkspaceSettings;
import com.fabula.api.workspace.WorkspaceSettingsRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class MessageService {
    public static final int MAX_BODY_CHARS = 4000; // BR-06, Unicode characters
    public static final int MAX_PINS = 50; // BR-14
    public static final int PAGE_SIZE = 50; // FR-MSG-03
    private static final Pattern MENTION = Pattern.compile(
            "<@([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})>");

    public record SendResult(boolean created, MessageDto message) {}

    private final MessageRepository messages;
    private final MessageMentionRepository mentions;
    private final MessageRevisionRepository revisions;
    private final ChannelAccessService access;
    private final ChannelMembershipRepository channelMemberships;
    private final WorkspaceMembershipRepository workspaceMemberships;
    private final WorkspaceSettingsRepository settings;
    private final UserRepository users;
    private final AuditLog audit;
    private final RealtimePublisher realtime;
    private final TransactionTemplate tx;
    private final List<MessageListener> listeners;

    /** Hook for other modules (unread indicators) that react to new or deleted messages. */
    public interface MessageListener {
        void onCreated(UUID workspaceId, Message m);

        void onDeleted(UUID workspaceId, Message m);
    }

    public MessageService(MessageRepository messages, MessageMentionRepository mentions, MessageRevisionRepository revisions,
            ChannelAccessService access, ChannelMembershipRepository channelMemberships,
            WorkspaceMembershipRepository workspaceMemberships, WorkspaceSettingsRepository settings, UserRepository users,
            AuditLog audit, RealtimePublisher realtime, TransactionTemplate tx, List<MessageListener> listeners) {
        this.messages = messages;
        this.mentions = mentions;
        this.revisions = revisions;
        this.access = access;
        this.channelMemberships = channelMemberships;
        this.workspaceMemberships = workspaceMemberships;
        this.settings = settings;
        this.users = users;
        this.audit = audit;
        this.realtime = realtime;
        this.tx = tx;
        this.listeners = listeners;
    }

    // ---------- helpers ----------

    public static List<UUID> parseMentions(String body) {
        Set<UUID> ids = new LinkedHashSet<>();
        Matcher m = MENTION.matcher(body);
        while (m.find()) ids.add(UUID.fromString(m.group(1)));
        return List.copyOf(ids);
    }

    private static void validateBody(String body) {
        if (body.isBlank()) throw ApiException.validation("body", "Message cannot be empty");
        if (body.codePointCount(0, body.length()) > MAX_BODY_CHARS) {
            throw ApiException.validation("body", "Message can be at most " + MAX_BODY_CHARS + " characters");
        }
    }

    private void requireMentionsAreMembers(UUID channelId, List<UUID> ids) {
        for (UUID id : ids) {
            if (channelMemberships.findByChannelIdAndUserId(channelId, id).isEmpty()) {
                throw ApiException.validation("body", "Only channel members can be mentioned");
            }
        }
    }

    /** Converts messages to DTOs; deleted text is never included (FR-MSG-05). */
    public List<MessageDto> toDtos(UUID workspaceId, List<Message> list) {
        if (list.isEmpty()) return List.of();
        Set<UUID> authorIds = list.stream().map(Message::getAuthorUserId).collect(Collectors.toSet());
        Map<UUID, User> authors = users.findAllById(authorIds).stream().collect(Collectors.toMap(User::getId, u -> u));
        Set<UUID> deactivated = authorIds.stream()
                .filter(id -> workspaceMemberships.findByWorkspaceIdAndUserId(workspaceId, id)
                        .map(w -> w.getStatus() == MembershipStatus.DEACTIVATED).orElse(false))
                .collect(Collectors.toSet());
        Map<UUID, List<UUID>> mentionMap = mentions.findByMessageIdIn(list.stream().map(Message::getId).toList()).stream()
                .collect(Collectors.groupingBy(MessageMention::getMessageId,
                        Collectors.mapping(MessageMention::getMentionedUserId, Collectors.toList())));
        return list.stream().map(m -> {
            User a = authors.get(m.getAuthorUserId());
            boolean del = m.isDeleted();
            return new MessageDto(m.getId(), m.getChannelId(), m.getClientMessageId(),
                    new MessageDto.Author(a.getId(), a.getDisplayName(), deactivated.contains(a.getId())),
                    del ? null : m.getBody(), del, m.isEdited(), m.getEditedAt(), m.getCreatedAt(), m.getDeletedAt(),
                    del ? null : m.getPinnedAt(), del ? null : m.getPinnedByUserId(),
                    del ? List.of() : mentionMap.getOrDefault(m.getId(), List.of()));
        }).toList();
    }

    private MessageDto toDto(UUID workspaceId, Message m) {
        return toDtos(workspaceId, List.of(m)).get(0);
    }

    private Message load(UUID channelId, UUID messageId) {
        return messages.findByIdAndChannelId(messageId, channelId)
                .orElseThrow(() -> ApiException.notFound("MESSAGE_NOT_FOUND", "Message not found"));
    }

    public record MessagePayload(MessageDto message) {}

    private void publish(String type, UUID workspaceId, MessageDto dto) {
        realtime.publish(RealtimeEvent.of(type, workspaceId, dto.channelId(), new MessagePayload(dto)),
                new Audience.Channel(dto.channelId()));
    }

    // ---------- FR-MSG-01 / FR-MSG-02 send ----------

    public SendResult send(AuthContext ctx, UUID channelId, UUID clientMessageId, String body) {
        ChannelAccess a = access.access(ctx, channelId);
        if (!a.member()) {
            throw ApiException.forbidden("NOT_CHANNEL_MEMBER", a.ghost()
                    ? "Join the channel to send messages (ghost mode is read-only)" : "Join the channel to send messages");
        }
        a.requireNotArchived();
        validateBody(body);
        Optional<Message> existing = messages.findByChannelIdAndAuthorUserIdAndClientMessageId(channelId, ctx.userId(), clientMessageId);
        if (existing.isPresent()) return new SendResult(false, toDto(ctx.workspaceId(), existing.get()));
        List<UUID> mentioned = parseMentions(body);
        requireMentionsAreMembers(channelId, mentioned);
        Message saved;
        try {
            saved = tx.execute(s -> {
                Message m = new Message();
                m.setChannelId(channelId);
                m.setAuthorUserId(ctx.userId());
                m.setClientMessageId(clientMessageId);
                m.setBody(body);
                messages.saveAndFlush(m);
                mentioned.forEach(u -> mentions.save(new MessageMention(m.getId(), u)));
                return m;
            });
        } catch (DataIntegrityViolationException e) {
            // A concurrent retry stored it first: return that one (stored only once).
            Message m = messages.findByChannelIdAndAuthorUserIdAndClientMessageId(channelId, ctx.userId(), clientMessageId).orElseThrow();
            return new SendResult(false, toDto(ctx.workspaceId(), m));
        }
        Message reloaded = messages.findById(saved.getId()).orElseThrow(); // includes the database seq
        MessageDto dto = toDto(ctx.workspaceId(), reloaded);
        publish("message.created", ctx.workspaceId(), dto);
        listeners.forEach(l -> l.onCreated(ctx.workspaceId(), reloaded));
        return new SendResult(true, dto);
    }

    // ---------- FR-MSG-03 history ----------

    public MessagePage list(AuthContext ctx, UUID channelId, UUID before, UUID after, UUID around, Integer limitParam) {
        access.access(ctx, channelId).requireRead();
        int limit = limitParam == null ? PAGE_SIZE : Math.max(1, Math.min(100, limitParam));
        if (after != null) {
            // Newer messages, oldest first: fills the gap after a reconnect.
            long seq = load(channelId, after).getSeq();
            List<Message> rows = messages.findByChannelIdAndSeqGreaterThanOrderBySeqAsc(channelId, seq, PageRequest.of(0, limit + 1));
            return new MessagePage(toDtos(ctx.workspaceId(), rows.subList(0, Math.min(limit, rows.size()))), true, rows.size() > limit);
        }
        if (around != null) {
            long seq = load(channelId, around).getSeq();
            int half = limit / 2;
            List<Message> older = messages.findByChannelIdAndSeqLessThanOrderBySeqDesc(channelId, seq, PageRequest.of(0, half + 1));
            List<Message> newer = messages.findByChannelIdAndSeqGreaterThanEqualOrderBySeqAsc(channelId, seq, PageRequest.of(0, limit - half + 1));
            List<Message> page = new ArrayList<>(older.subList(0, Math.min(half, older.size())));
            Collections.reverse(page);
            page.addAll(newer.subList(0, Math.min(limit - half, newer.size())));
            return new MessagePage(toDtos(ctx.workspaceId(), page), older.size() > half, newer.size() > limit - half);
        }
        // Latest page, or older messages before a cursor (scrolling up); returned oldest first.
        List<Message> rows = before == null
                ? messages.findByChannelIdOrderBySeqDesc(channelId, PageRequest.of(0, limit + 1))
                : messages.findByChannelIdAndSeqLessThanOrderBySeqDesc(channelId, load(channelId, before).getSeq(), PageRequest.of(0, limit + 1));
        List<Message> page = new ArrayList<>(rows.subList(0, Math.min(limit, rows.size())));
        Collections.reverse(page);
        return new MessagePage(toDtos(ctx.workspaceId(), page), rows.size() > limit, before != null);
    }

    public MessageDto get(AuthContext ctx, UUID channelId, UUID messageId) {
        access.access(ctx, channelId).requireRead();
        return toDto(ctx.workspaceId(), load(channelId, messageId));
    }

    // ---------- FR-MSG-04 edit ----------

    @Transactional
    public MessageDto edit(AuthContext ctx, UUID channelId, UUID messageId, String body) {
        ChannelAccess a = access.access(ctx, channelId).requireRead();
        Message m = load(channelId, messageId);
        if (!m.getAuthorUserId().equals(ctx.userId())) {
            throw ApiException.forbidden("NOT_MESSAGE_AUTHOR", "You can edit only your own messages");
        }
        if (m.isDeleted()) throw ApiException.conflict("MESSAGE_DELETED", "Deleted messages cannot be edited");
        a.requireNotArchived();
        validateBody(body);
        if (body.equals(m.getBody())) return toDto(ctx.workspaceId(), m);
        List<UUID> mentioned = parseMentions(body);
        requireMentionsAreMembers(channelId, mentioned);

        int retentionDays = settings.findById(ctx.workspaceId()).map(WorkspaceSettings::getAuditRetentionDays)
                .orElse(WorkspaceSettings.DEFAULT_AUDIT_RETENTION_DAYS);
        Instant now = Instant.now();
        MessageRevision rev = new MessageRevision(); // previous version kept for the audit period (BR-07)
        rev.setMessageId(messageId);
        rev.setBody(m.getBody());
        rev.setReplacedAt(now);
        rev.setValidUntil(now.plus(Duration.ofDays(retentionDays)));
        revisions.save(rev);
        mentions.deleteByMessageId(messageId);
        mentioned.forEach(u -> mentions.save(new MessageMention(messageId, u)));
        m.setBody(body);
        m.setEdited(true);
        m.setEditedAt(now);
        messages.saveAndFlush(m);
        MessageDto dto = toDto(ctx.workspaceId(), m);
        publish("message.updated", ctx.workspaceId(), dto);
        return dto;
    }

    // ---------- FR-MSG-05 delete ----------

    @Transactional
    public void delete(AuthContext ctx, UUID channelId, UUID messageId) {
        ChannelAccess a = access.access(ctx, channelId).requireRead();
        Message m = load(channelId, messageId);
        boolean author = m.getAuthorUserId().equals(ctx.userId());
        if (!author && !a.canManage()) throw ApiException.forbidden("NOT_MESSAGE_AUTHOR", "You can delete only your own messages");
        if (m.isDeleted()) throw ApiException.conflict("MESSAGE_DELETED", "The message is already deleted");
        m.setDeletedAt(Instant.now());
        m.setDeletedByUserId(ctx.userId());
        m.setPinnedAt(null); // a deleted pinned message is unpinned
        m.setPinnedByUserId(null);
        messages.save(m);
        if (!author) {
            audit.record(ctx.workspaceId(), ctx.userId(), AuditAction.MESSAGE_DELETED_BY_MODERATOR, AuditTargetType.MESSAGE,
                    messageId, m.getAuthorUserId(), Map.of("channelId", channelId.toString(),
                            "channelName", a.channel().getName(), "authorUserId", m.getAuthorUserId().toString()));
        }
        publish("message.deleted", ctx.workspaceId(), toDto(ctx.workspaceId(), m));
        listeners.forEach(l -> l.onDeleted(ctx.workspaceId(), m));
    }

    // ---------- FR-MSG-06 pin ----------

    @Transactional
    public MessageDto setPinned(AuthContext ctx, UUID channelId, UUID messageId, boolean pin) {
        access.access(ctx, channelId).requireManage().requireNotArchived();
        Message m = load(channelId, messageId);
        if (m.isDeleted()) throw ApiException.conflict("MESSAGE_DELETED", "Deleted messages cannot be pinned");
        if (pin == (m.getPinnedAt() != null)) return toDto(ctx.workspaceId(), m);
        if (pin && messages.countByChannelIdAndPinnedAtIsNotNullAndDeletedAtIsNull(channelId) >= MAX_PINS) {
            throw ApiException.conflict("PIN_LIMIT_REACHED", "A channel can have at most " + MAX_PINS + " pinned messages");
        }
        m.setPinnedAt(pin ? Instant.now() : null);
        m.setPinnedByUserId(pin ? ctx.userId() : null);
        messages.save(m);
        MessageDto dto = toDto(ctx.workspaceId(), m);
        publish("message.updated", ctx.workspaceId(), dto);
        return dto;
    }

    public MessageList pinned(AuthContext ctx, UUID channelId) {
        access.access(ctx, channelId).requireRead();
        return new MessageList(toDtos(ctx.workspaceId(),
                messages.findByChannelIdAndPinnedAtIsNotNullAndDeletedAtIsNullOrderByPinnedAtDesc(channelId)));
    }
}
