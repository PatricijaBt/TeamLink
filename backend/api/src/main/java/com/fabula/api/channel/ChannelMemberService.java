package com.fabula.api.channel;

import com.fabula.api.auth.AuthContext;
import com.fabula.api.common.ApiException;
import com.fabula.api.notification.NotificationType;
import com.fabula.api.notification.Notifier;
import com.fabula.api.user.User;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.MembershipStatus;
import com.fabula.api.workspace.WorkspaceMembership;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** FR-CH-05: manage members and managers (BR-03). */
@Service
public class ChannelMemberService {
    public record Member(UUID userId, String displayName, String email, ChannelRole role, Instant joinedAt, boolean deactivated,
            com.fabula.api.realtime.Presence presence) {}

    public record Candidate(UUID userId, String displayName, String email) {}

    private final ChannelAccessService access;
    private final ChannelMembershipRepository channelMemberships;
    private final WorkspaceMembershipRepository workspaceMemberships;
    private final UserRepository users;
    private final ChannelService channels;
    private final Notifier notifier;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    public ChannelMemberService(ChannelAccessService access, ChannelMembershipRepository channelMemberships,
            WorkspaceMembershipRepository workspaceMemberships, UserRepository users, ChannelService channels, Notifier notifier,
            org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.access = access;
        this.channelMemberships = channelMemberships;
        this.workspaceMemberships = workspaceMemberships;
        this.users = users;
        this.channels = channels;
        this.notifier = notifier;
    }

    private static boolean matches(User u, String q) {
        if (q == null || q.isBlank()) return true;
        String s = q.trim().toLowerCase(Locale.ROOT);
        return u.getDisplayName().toLowerCase(Locale.ROOT).contains(s) || u.getEmail().contains(s);
    }

    public List<Member> list(AuthContext ctx, UUID channelId, String q) {
        access.access(ctx, channelId).requireRead();
        java.util.Map<UUID, com.fabula.api.realtime.Presence> presence = new java.util.HashMap<>();
        jdbc.sql("SELECT user_id, status FROM user_presence WHERE workspace_id = ?").param(ctx.workspaceId())
                .query((rs, i) -> presence.put(rs.getObject(1, UUID.class), com.fabula.api.realtime.Presence.valueOf(rs.getString(2))))
                .list();
        return channelMemberships.findByChannelId(channelId).stream()
                .map(m -> {
                    User u = users.findById(m.getUserId()).orElseThrow();
                    boolean deactivated = workspaceMemberships.findByWorkspaceIdAndUserId(ctx.workspaceId(), u.getId())
                            .map(w -> w.getStatus() != MembershipStatus.ACTIVE).orElse(true);
                    return matches(u, q) ? new Member(u.getId(), u.getDisplayName(), u.getEmail(), m.getRole(), m.getJoinedAt(), deactivated,
                            deactivated ? com.fabula.api.realtime.Presence.OFFLINE
                                    : presence.getOrDefault(u.getId(), com.fabula.api.realtime.Presence.OFFLINE)) : null;
                })
                .filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparing((Member m) -> m.role() == ChannelRole.MANAGER ? 0 : 1)
                        .thenComparing(Member::displayName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /** Active workspace members not yet in the channel, searched by name or email (max 20). */
    public List<Candidate> candidates(AuthContext ctx, UUID channelId, String q) {
        access.access(ctx, channelId).requireManage();
        Set<UUID> inChannel = channelMemberships.findByChannelId(channelId).stream()
                .map(ChannelMembership::getUserId).collect(Collectors.toSet());
        return workspaceMemberships.findByWorkspaceIdAndStatus(ctx.workspaceId(), MembershipStatus.ACTIVE).stream()
                .filter(w -> !inChannel.contains(w.getUserId()))
                .map(w -> users.findById(w.getUserId()).orElseThrow())
                .filter(u -> matches(u, q))
                .sorted(Comparator.comparing(User::getDisplayName, String.CASE_INSENSITIVE_ORDER))
                .limit(20)
                .map(u -> new Candidate(u.getId(), u.getDisplayName(), u.getEmail()))
                .toList();
    }

    @Transactional
    public void add(AuthContext ctx, UUID channelId, UUID userId) {
        ChannelAccess a = access.access(ctx, channelId).requireManage();
        boolean active = workspaceMemberships.findByWorkspaceIdAndUserId(ctx.workspaceId(), userId)
                .map(WorkspaceMembership::isActive).orElse(false);
        if (!active) throw ApiException.validation("userId", "Only active workspace members can be added");
        if (channelMemberships.findByChannelIdAndUserId(channelId, userId).isPresent()) {
            throw ApiException.conflict("ALREADY_CHANNEL_MEMBER", "The user is already a member of this channel");
        }
        ChannelMembership m = new ChannelMembership();
        m.setChannelId(channelId);
        m.setUserId(userId);
        channelMemberships.save(m);
        channels.publishMembershipChanged(ctx.workspaceId(), channelId, userId, "ADDED", ChannelRole.MEMBER);
        notifier.notify(ctx.workspaceId(), List.of(userId), ctx.userId(), channelId, NotificationType.CHANNEL_MEMBER_ADDED,
                ctx.displayName() + " added you to #" + a.channel().getName());
    }

    private ChannelMembership membership(UUID channelId, UUID userId) {
        return channelMemberships.findByChannelIdAndUserId(channelId, userId)
                .orElseThrow(() -> ApiException.notFound("NOT_CHANNEL_MEMBER", "The user is not a member of this channel"));
    }

    @Transactional
    public void remove(AuthContext ctx, UUID channelId, UUID userId) {
        ChannelAccess a = access.access(ctx, channelId).requireManage();
        ChannelMembership m = membership(channelId, userId);
        if (m.getRole() == ChannelRole.MANAGER && channelMemberships.activeManagerCount(channelId, ctx.workspaceId()) <= 1) {
            throw ApiException.conflict("LAST_MANAGER", "The last Channel Manager cannot be removed. Assign another manager first.");
        }
        channelMemberships.delete(m);
        channels.publishMembershipChanged(ctx.workspaceId(), channelId, userId, "REMOVED", null);
        notifier.notify(ctx.workspaceId(), List.of(userId), ctx.userId(), channelId, NotificationType.CHANNEL_MEMBER_REMOVED,
                ctx.displayName() + " removed you from #" + a.channel().getName());
    }

    @Transactional
    public void setRole(AuthContext ctx, UUID channelId, UUID userId, ChannelRole role) {
        ChannelAccess a = access.access(ctx, channelId).requireManage();
        ChannelMembership m = membership(channelId, userId);
        if (m.getRole() == role) return;
        if (role == ChannelRole.MANAGER) {
            boolean active = workspaceMemberships.findByWorkspaceIdAndUserId(ctx.workspaceId(), userId)
                    .map(WorkspaceMembership::isActive).orElse(false);
            if (!active) throw ApiException.validation("userId", "A deactivated user cannot become a Channel Manager");
        } else if (channelMemberships.activeManagerCount(channelId, ctx.workspaceId()) <= 1) {
            throw ApiException.conflict("LAST_MANAGER", "The last Channel Manager cannot be demoted. Assign another manager first.");
        }
        m.setRole(role);
        channelMemberships.save(m);
        channels.publishMembershipChanged(ctx.workspaceId(), channelId, userId, "ROLE_CHANGED", role);
        String name = a.channel().getName();
        notifier.notify(ctx.workspaceId(), List.of(userId), ctx.userId(), channelId,
                role == ChannelRole.MANAGER ? NotificationType.CHANNEL_MANAGER_GRANTED : NotificationType.CHANNEL_MANAGER_REVOKED,
                role == ChannelRole.MANAGER ? "You are now a Channel Manager of #" + name : "You are no longer a Channel Manager of #" + name);
    }
}
