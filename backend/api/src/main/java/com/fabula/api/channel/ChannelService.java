package com.fabula.api.channel;

import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditLog;
import com.fabula.api.audit.AuditTargetType;
import com.fabula.api.auth.AuthContext;
import com.fabula.api.channel.ChannelDtos.*;
import com.fabula.api.common.ApiException;
import com.fabula.api.notification.NotificationType;
import com.fabula.api.notification.Notifier;
import com.fabula.api.realtime.Audience;
import com.fabula.api.realtime.RealtimeEvent;
import com.fabula.api.realtime.RealtimePublisher;
import com.fabula.api.workspace.WorkspaceSettings;
import com.fabula.api.workspace.WorkspaceSettingsRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChannelService {
    private static final Comparator<ChannelDto> BY_NAME = Comparator.comparing(ChannelDto::name, String.CASE_INSENSITIVE_ORDER);

    private final ChannelRepository channels;
    private final ChannelMembershipRepository memberships;
    private final ChannelAccessService access;
    private final WorkspaceSettingsRepository settings;
    private final AuditLog audit;
    private final Notifier notifier;
    private final RealtimePublisher realtime;
    private final UnreadService unread;

    public ChannelService(ChannelRepository channels, ChannelMembershipRepository memberships, ChannelAccessService access,
            WorkspaceSettingsRepository settings, AuditLog audit, Notifier notifier, RealtimePublisher realtime,
            UnreadService unread) {
        this.unread = unread;
        this.channels = channels;
        this.memberships = memberships;
        this.access = access;
        this.settings = settings;
        this.audit = audit;
        this.notifier = notifier;
        this.realtime = realtime;
    }

    public ChannelDto dto(Channel c, ChannelRole myRole, boolean ghost, Boolean isMember) {
        return dto(c, myRole, ghost, isMember, 0);
    }

    public ChannelDto dto(Channel c, ChannelRole myRole, boolean ghost, Boolean isMember, int unreadCount) {
        return new ChannelDto(c.getId(), c.getName(), c.getDescription(), c.getVisibility(), c.getCreatedByUserId(),
                c.getCreatedAt(), c.getArchivedAt(), c.isArchived(), (int) memberships.countByChannelId(c.getId()),
                myRole, ghost, unreadCount, unreadCount > 0, isMember);
    }

    private static ApiException nameTaken() {
        return ApiException.conflict("CHANNEL_NAME_TAKEN", "A channel with this name already exists");
    }

    private static String clean(String description) {
        return description == null || description.isBlank() ? null : description.trim();
    }

    // ---------- FR-CH-01 create ----------
    @Transactional
    public ChannelDto create(AuthContext ctx, CreateChannel req) {
        String name = req.name().trim();
        if (name.isEmpty()) throw ApiException.validation("name", "Name is required");
        Integer limit = settings.findById(ctx.workspaceId()).map(WorkspaceSettings::getMaxChannelsPerUser).orElse(null);
        if (limit != null && channels.countByWorkspaceIdAndCreatedByUserIdAndDeletedAtIsNull(ctx.workspaceId(), ctx.userId()) >= limit) {
            throw ApiException.conflict("CHANNEL_LIMIT_REACHED", "You have reached the limit of " + limit + " channels you can create");
        }
        if (channels.existsByWorkspaceIdAndDeletedAtIsNullAndNameIgnoreCase(ctx.workspaceId(), name)) throw nameTaken();
        Channel c = new Channel();
        c.setWorkspaceId(ctx.workspaceId());
        c.setCreatedByUserId(ctx.userId());
        c.setName(name);
        c.setDescription(clean(req.description()));
        c.setVisibility(req.visibility());
        try {
            channels.saveAndFlush(c);
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
        ChannelMembership m = new ChannelMembership();
        m.setChannelId(c.getId());
        m.setUserId(ctx.userId());
        m.setRole(ChannelRole.MANAGER); // the creator is the first member and Channel Manager
        memberships.save(m);
        return dto(c, ChannelRole.MANAGER, false, null);
    }

    // ---------- FR-CH-03 list / browse / join ----------
    public MyChannels mine(AuthContext ctx) {
        Map<UUID, ChannelRole> roles = new LinkedHashMap<>();
        memberships.findByUserId(ctx.userId()).forEach(m -> roles.put(m.getChannelId(), m.getRole()));
        List<Channel> mine = channels.findMine(ctx.workspaceId(), ctx.userId());
        Map<UUID, Integer> counts = unread.countsForUser(ctx.userId(), mine.stream().map(Channel::getId).toList());
        List<ChannelDto> all = mine.stream()
                .map(c -> dto(c, roles.get(c.getId()), false, null, counts.getOrDefault(c.getId(), 0)))
                .sorted(BY_NAME).toList();
        return new MyChannels(all.stream().filter(c -> !c.isArchived()).toList(),
                all.stream().filter(ChannelDto::isArchived).toList());
    }

    public ChannelList browse(AuthContext ctx, String q) {
        String query = q == null || q.isBlank() ? null : q.trim();
        return new ChannelList(channels.browse(ctx.workspaceId(), query).stream()
                .map(c -> {
                    ChannelRole role = memberships.findByChannelIdAndUserId(c.getId(), ctx.userId()).map(ChannelMembership::getRole).orElse(null);
                    return dto(c, role, false, role != null);
                })
                .sorted(BY_NAME).toList());
    }

    public ChannelDto get(AuthContext ctx, UUID channelId) {
        ChannelAccess a = access.access(ctx, channelId);
        int n = a.member() ? unread.countsForUser(ctx.userId(), List.of(channelId)).getOrDefault(channelId, 0) : 0;
        return dto(a.channel(), a.member() ? a.membership().getRole() : null, a.ghost(), null, n);
    }

    @Transactional
    public ChannelDto join(AuthContext ctx, UUID channelId) {
        ChannelAccess a = access.access(ctx, channelId);
        if (a.member()) throw ApiException.conflict("ALREADY_CHANNEL_MEMBER", "You are already a member of this channel");
        // Private channels can be joined only by being added, except by administrators (FR-ADM-09).
        if (a.channel().getVisibility() == ChannelVisibility.PRIVATE && !a.admin()) {
            throw ApiException.forbidden("PRIVATE_CHANNEL", "Private channels can be joined only when a manager adds you");
        }
        ChannelMembership m = new ChannelMembership();
        m.setChannelId(channelId);
        m.setUserId(ctx.userId());
        memberships.save(m);
        publishMembershipChanged(ctx.workspaceId(), channelId, ctx.userId(), "JOINED", ChannelRole.MEMBER);
        return get(ctx, channelId);
    }

    // ---------- FR-CH-04 leave ----------
    @Transactional
    public void leave(AuthContext ctx, UUID channelId) {
        ChannelAccess a = access.access(ctx, channelId);
        if (!a.member()) throw ApiException.conflict("NOT_CHANNEL_MEMBER", "You are not a member of this channel");
        if (a.manager() && memberships.activeManagerCount(channelId, ctx.workspaceId()) <= 1) {
            throw ApiException.conflict("LAST_MANAGER", "You are the last Channel Manager. Assign another manager before leaving.");
        }
        memberships.delete(a.membership());
        publishMembershipChanged(ctx.workspaceId(), channelId, ctx.userId(), "LEFT", null);
    }

    // ---------- FR-CH-07 edit ----------
    @Transactional
    public ChannelDto edit(AuthContext ctx, UUID channelId, EditChannel req) {
        ChannelAccess a = access.access(ctx, channelId).requireManage().requireNotArchived();
        Channel c = a.channel();
        String oldName = c.getName();
        boolean renamed = false;
        if (req.name() != null) {
            String name = req.name().trim();
            if (name.isEmpty()) throw ApiException.validation("name", "Name is required");
            if (!name.equals(oldName)) {
                if (channels.existsByWorkspaceIdAndDeletedAtIsNullAndNameIgnoreCaseAndIdNot(ctx.workspaceId(), name, channelId)) throw nameTaken();
                c.setName(name);
                renamed = true;
            }
        }
        if (req.description() != null) c.setDescription(clean(req.description()));
        try {
            channels.saveAndFlush(c);
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
        publishChannelUpdated(c, renamed ? "RENAMED" : "EDITED");
        if (renamed) {
            notifier.notify(ctx.workspaceId(), memberships.memberIds(channelId), ctx.userId(), channelId,
                    NotificationType.CHANNEL_RENAMED, "Channel #" + oldName + " was renamed to #" + c.getName());
        }
        return get(ctx, channelId);
    }

    // ---------- FR-CH-08 archive / restore ----------
    @Transactional
    public ChannelDto setArchived(AuthContext ctx, UUID channelId, boolean archive) {
        ChannelAccess a = access.access(ctx, channelId).requireManage();
        Channel c = a.channel();
        if (archive == c.isArchived()) {
            throw archive ? ApiException.conflict("CHANNEL_ARCHIVED", "The channel is already archived")
                    : ApiException.conflict("CHANNEL_NOT_ARCHIVED", "The channel is not archived");
        }
        c.setArchivedAt(archive ? Instant.now() : null);
        channels.save(c);
        audit.record(ctx.workspaceId(), ctx.userId(), archive ? AuditAction.CHANNEL_ARCHIVED : AuditAction.CHANNEL_RESTORED,
                AuditTargetType.CHANNEL, channelId, null, Map.of("channelName", c.getName()));
        publishChannelUpdated(c, archive ? "ARCHIVED" : "RESTORED");
        notifier.notify(ctx.workspaceId(), memberships.memberIds(channelId), ctx.userId(), channelId,
                archive ? NotificationType.CHANNEL_ARCHIVED : NotificationType.CHANNEL_RESTORED,
                "Channel #" + c.getName() + (archive ? " was archived" : " was restored"));
        return get(ctx, channelId);
    }

    // ---------- FR-CH-09 delete ----------
    @Transactional
    public void delete(AuthContext ctx, UUID channelId, String confirmName) {
        ChannelAccess a = access.access(ctx, channelId).requireManage();
        Channel c = a.channel();
        if (!c.getName().equals(confirmName)) {
            throw ApiException.validation("confirmName", "Type the channel name exactly to confirm deletion");
        }
        List<UUID> recipients = memberships.memberIds(channelId);
        c.setDeletedAt(Instant.now()); // content stays only for the audit period
        channels.save(c);
        audit.record(ctx.workspaceId(), ctx.userId(), AuditAction.CHANNEL_DELETED, AuditTargetType.CHANNEL, channelId, null,
                Map.of("channelName", c.getName(), "visibility", c.getVisibility().name()));
        publishChannelUpdated(c, "DELETED");
        notifier.notify(ctx.workspaceId(), recipients, ctx.userId(), null, NotificationType.CHANNEL_DELETED,
                "Channel #" + c.getName() + " was deleted");
    }

    // ---------- realtime ----------
    public record ChannelEventPayload(String change, ChannelSummary channel) {}

    public record ChannelSummary(UUID id, String name, String description, ChannelVisibility visibility,
            Instant archivedAt, boolean deleted) {}

    private void publishChannelUpdated(Channel c, String change) {
        realtime.publish(RealtimeEvent.of("channel.updated", c.getWorkspaceId(), c.getId(),
                new ChannelEventPayload(change, new ChannelSummary(c.getId(), c.getName(), c.getDescription(),
                        c.getVisibility(), c.getArchivedAt(), c.getDeletedAt() != null))),
                new Audience.Channel(c.getId()));
    }

    public record MembershipPayload(UUID channelId, UUID userId, String change, ChannelRole role) {}

    public void publishMembershipChanged(UUID workspaceId, UUID channelId, UUID userId, String change, ChannelRole role) {
        realtime.publish(RealtimeEvent.of("membership.changed", workspaceId, channelId,
                new MembershipPayload(channelId, userId, change, role)),
                new Audience.Channel(channelId, List.of(userId)));
    }
}
