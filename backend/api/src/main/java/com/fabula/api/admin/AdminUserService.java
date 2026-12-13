package com.fabula.api.admin;

import com.fabula.api.admin.AdminDtos.*;
import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditLog;
import com.fabula.api.audit.AuditTargetType;
import com.fabula.api.auth.AuthContext;
import com.fabula.api.auth.AuthService;
import com.fabula.api.auth.SessionRepository;
import com.fabula.api.channel.Channel;
import com.fabula.api.channel.ChannelMemberService;
import com.fabula.api.channel.ChannelMembership;
import com.fabula.api.channel.ChannelMembershipRepository;
import com.fabula.api.channel.ChannelRepository;
import com.fabula.api.channel.ChannelRole;
import com.fabula.api.common.ApiException;
import com.fabula.api.notification.NotificationType;
import com.fabula.api.notification.Notifier;
import com.fabula.api.user.User;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.MembershipStatus;
import com.fabula.api.workspace.WorkspaceMembership;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import com.fabula.api.workspace.WorkspaceRole;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** User directory, role change, deactivation and reactivation (FR-ADM-03 to FR-ADM-05). */
@Service
public class AdminUserService {
    private final WorkspaceMembershipRepository memberships;
    private final UserRepository users;
    private final ChannelRepository channels;
    private final ChannelMembershipRepository channelMemberships;
    private final ChannelMemberService channelMembers;
    private final SessionRepository sessions;
    private final AuthService auth;
    private final AuditLog audit;
    private final Notifier notifier;

    public AdminUserService(WorkspaceMembershipRepository memberships, UserRepository users, ChannelRepository channels,
            ChannelMembershipRepository channelMemberships, ChannelMemberService channelMembers, SessionRepository sessions,
            AuthService auth, AuditLog audit, Notifier notifier) {
        this.memberships = memberships;
        this.users = users;
        this.channels = channels;
        this.channelMemberships = channelMemberships;
        this.channelMembers = channelMembers;
        this.sessions = sessions;
        this.auth = auth;
        this.audit = audit;
        this.notifier = notifier;
    }

    // ---------- FR-ADM-03 ----------
    public DirectoryList directory(AuthContext ctx, String q, MembershipStatus status) {
        String query = q == null || q.isBlank() ? null : q.trim().toLowerCase(Locale.ROOT);
        List<WorkspaceMembership> ms = status == null ? memberships.findByWorkspaceId(ctx.workspaceId())
                : memberships.findByWorkspaceIdAndStatus(ctx.workspaceId(), status);
        Map<UUID, User> byId = users.findAllById(ms.stream().map(WorkspaceMembership::getUserId).toList()).stream()
                .collect(Collectors.toMap(User::getId, u -> u));
        return new DirectoryList(ms.stream()
                .map(m -> {
                    User u = byId.get(m.getUserId());
                    return new DirectoryUser(u.getId(), u.getDisplayName(), u.getEmail(), m.getRole(), m.getStatus(),
                            m.getJoinedAt(), m.getDeactivatedAt());
                })
                .filter(d -> query == null || d.displayName().toLowerCase(Locale.ROOT).contains(query)
                        || d.email().toLowerCase(Locale.ROOT).contains(query))
                .sorted(Comparator.comparing(DirectoryUser::displayName, String.CASE_INSENSITIVE_ORDER))
                .toList());
    }

    private WorkspaceMembership membership(AuthContext ctx, UUID userId) {
        return memberships.findByWorkspaceIdAndUserId(ctx.workspaceId(), userId)
                .orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "User not found in this workspace"));
    }

    /** BR-17: the workspace always keeps at least one active administrator. */
    private void requireAnotherActiveAdmin(AuthContext ctx, WorkspaceMembership m, String message) {
        if (m.getRole() != WorkspaceRole.ADMINISTRATOR || !m.isActive()) return;
        long admins = memberships.findByWorkspaceIdAndStatus(ctx.workspaceId(), MembershipStatus.ACTIVE).stream()
                .filter(x -> x.getRole() == WorkspaceRole.ADMINISTRATOR).count();
        if (admins <= 1) throw ApiException.conflict("LAST_ADMINISTRATOR", message);
    }

    // ---------- FR-ADM-04 ----------
    @Transactional
    public DirectoryUser changeRole(AuthContext ctx, UUID userId, WorkspaceRole role) {
        WorkspaceMembership m = membership(ctx, userId);
        if (!m.isActive()) throw ApiException.conflict("USER_DEACTIVATED", "Reactivate the user before changing their role");
        WorkspaceRole from = m.getRole();
        if (from != role) {
            if (role == WorkspaceRole.MEMBER) {
                requireAnotherActiveAdmin(ctx, m, "The last active Workspace Administrator cannot be demoted");
            }
            m.setRole(role);
            memberships.save(m);
            audit.record(ctx.workspaceId(), ctx.userId(), AuditAction.ROLE_CHANGED, AuditTargetType.USER, userId, userId,
                    Map.of("from", from.name(), "to", role.name()));
            notifier.notify(ctx.workspaceId(), List.of(userId), ctx.userId(), null, NotificationType.WORKSPACE_ROLE_CHANGED,
                    role == WorkspaceRole.ADMINISTRATOR ? "You are now a Workspace Administrator"
                            : "Your workspace role was changed to Member");
        }
        return toDirectory(m);
    }

    private DirectoryUser toDirectory(WorkspaceMembership m) {
        User u = users.findById(m.getUserId()).orElseThrow();
        return new DirectoryUser(u.getId(), u.getDisplayName(), u.getEmail(), m.getRole(), m.getStatus(), m.getJoinedAt(),
                m.getDeactivatedAt());
    }

    // ---------- FR-ADM-05 ----------
    /** Channels where the user is the only active Channel Manager (BR-03). */
    public DeactivationCheck deactivationCheck(AuthContext ctx, UUID userId) {
        membership(ctx, userId);
        return new DeactivationCheck(soleManagerChannels(ctx, userId).stream().map(c -> {
            List<UUID> memberIds = channelMemberships.memberIds(c.getId()).stream().filter(id -> !id.equals(userId)).toList();
            Set<UUID> active = memberships.findByWorkspaceIdAndStatus(ctx.workspaceId(), MembershipStatus.ACTIVE).stream()
                    .map(WorkspaceMembership::getUserId).collect(Collectors.toSet());
            List<UserRef> members = users.findAllById(memberIds.stream().filter(active::contains).toList()).stream()
                    .map(u -> new UserRef(u.getId(), u.getDisplayName()))
                    .sorted(Comparator.comparing(UserRef::displayName, String.CASE_INSENSITIVE_ORDER)).toList();
            return new ChannelNeedingManager(c.getId(), c.getName(), c.getVisibility(), members);
        }).toList());
    }

    private List<Channel> soleManagerChannels(AuthContext ctx, UUID userId) {
        return channelMemberships.findByUserId(userId).stream()
                .filter(cm -> cm.getRole() == ChannelRole.MANAGER)
                .map(cm -> channels.findByIdAndWorkspaceIdAndDeletedAtIsNull(cm.getChannelId(), ctx.workspaceId()).orElse(null))
                .filter(c -> c != null && channelMemberships.activeManagerCount(c.getId(), ctx.workspaceId()) <= 1)
                .sorted(Comparator.comparing(Channel::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional
    public DirectoryUser deactivate(AuthContext ctx, UUID userId, List<Replacement> replacements) {
        WorkspaceMembership m = membership(ctx, userId);
        if (!m.isActive()) throw ApiException.conflict("USER_ALREADY_DEACTIVATED", "The user is already deactivated");
        requireAnotherActiveAdmin(ctx, m, "The last active Workspace Administrator cannot be deactivated");

        // A replacement manager must be assigned before the deactivation is completed (FR-ADM-05, BR-03).
        Map<UUID, UUID> chosen = new HashMap<>();
        if (replacements != null) replacements.forEach(r -> chosen.put(r.channelId(), r.userId()));
        List<Channel> needing = soleManagerChannels(ctx, userId);
        List<Channel> missing = needing.stream().filter(c -> !chosen.containsKey(c.getId())).toList();
        if (!missing.isEmpty()) {
            throw ApiException.conflict("REPLACEMENT_MANAGER_REQUIRED", "Assign a new Channel Manager for: "
                    + missing.stream().map(c -> "#" + c.getName()).collect(Collectors.joining(", ")));
        }
        for (Channel c : needing) {
            UUID replacement = chosen.get(c.getId());
            if (replacement.equals(userId)) {
                throw ApiException.validation("replacements", "The user being deactivated cannot be the replacement");
            }
            boolean member = channelMemberships.findByChannelIdAndUserId(c.getId(), replacement).isPresent();
            if (!member) channelMembers.add(ctx, c.getId(), replacement);
            channelMembers.setRole(ctx, c.getId(), replacement, ChannelRole.MANAGER);
        }

        m.setStatus(MembershipStatus.DEACTIVATED);
        m.setDeactivatedAt(Instant.now());
        memberships.save(m);
        // Sessions and real-time connections in this workspace end at once.
        auth.revoke(sessions.findByUserIdAndWorkspaceIdAndRevokedAtIsNull(userId, ctx.workspaceId()));
        audit.record(ctx.workspaceId(), ctx.userId(), AuditAction.USER_DEACTIVATED, AuditTargetType.USER, userId, userId, null);
        return toDirectory(m);
    }

    @Transactional
    public DirectoryUser reactivate(AuthContext ctx, UUID userId) {
        WorkspaceMembership m = membership(ctx, userId);
        if (m.isActive()) throw ApiException.conflict("USER_ALREADY_ACTIVE", "The user is already active");
        m.setStatus(MembershipStatus.ACTIVE);
        m.setDeactivatedAt(null);
        memberships.save(m); // channel memberships were kept and apply again (BR-09)
        audit.record(ctx.workspaceId(), ctx.userId(), AuditAction.USER_REACTIVATED, AuditTargetType.USER, userId, userId, null);
        return toDirectory(m);
    }
}
