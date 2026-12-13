package com.fabula.api.admin;

import com.fabula.api.admin.AdminDtos.*;
import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditLog;
import com.fabula.api.audit.AuditTargetType;
import com.fabula.api.auth.AuthContext;
import com.fabula.api.channel.Channel;
import com.fabula.api.channel.ChannelMembership;
import com.fabula.api.channel.ChannelMembershipRepository;
import com.fabula.api.channel.ChannelRepository;
import com.fabula.api.channel.ChannelRole;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.WorkspaceSettings;
import com.fabula.api.workspace.WorkspaceSettingsRepository;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Workspace settings (FR-ADM-08) and the all-channels view (FR-ADM-09). */
@Service
public class AdminWorkspaceService {
    private final WorkspaceSettingsRepository settings;
    private final ChannelRepository channels;
    private final ChannelMembershipRepository channelMemberships;
    private final UserRepository users;
    private final AuditLog audit;

    public AdminWorkspaceService(WorkspaceSettingsRepository settings, ChannelRepository channels,
            ChannelMembershipRepository channelMemberships, UserRepository users, AuditLog audit) {
        this.settings = settings;
        this.channels = channels;
        this.channelMemberships = channelMemberships;
        this.users = users;
        this.audit = audit;
    }

    private WorkspaceSettings load(AuthContext ctx) {
        return settings.findById(ctx.workspaceId()).orElseGet(() -> {
            WorkspaceSettings s = new WorkspaceSettings();
            s.setWorkspaceId(ctx.workspaceId());
            return s;
        });
    }

    private static Settings dto(WorkspaceSettings s) {
        return new Settings(s.getAuditRetentionDays(), s.getMaxChannelsPerUser(), s.getUpdatedAt());
    }

    public Settings get(AuthContext ctx) {
        return dto(load(ctx));
    }

    @Transactional
    public Settings update(AuthContext ctx, UpdateSettings req) {
        WorkspaceSettings s = load(ctx);
        Map<String, Object> changes = new LinkedHashMap<>();
        if (s.getAuditRetentionDays() != req.auditRetentionDays()) {
            changes.put("auditRetentionDaysFrom", s.getAuditRetentionDays());
            changes.put("auditRetentionDaysTo", req.auditRetentionDays());
            s.setAuditRetentionDays(req.auditRetentionDays());
        }
        if (!Objects.equals(s.getMaxChannelsPerUser(), req.maxChannelsPerUser())) {
            changes.put("maxChannelsPerUserFrom", s.getMaxChannelsPerUser());
            changes.put("maxChannelsPerUserTo", req.maxChannelsPerUser());
            s.setMaxChannelsPerUser(req.maxChannelsPerUser());
        }
        if (!changes.isEmpty()) {
            s = settings.saveAndFlush(s);
            audit.record(ctx.workspaceId(), ctx.userId(), AuditAction.WORKSPACE_SETTINGS_CHANGED, AuditTargetType.WORKSPACE,
                    ctx.workspaceId(), null, changes);
        }
        return dto(s);
    }

    public OversightList allChannels(AuthContext ctx) {
        return new OversightList(channels.findByWorkspaceIdAndDeletedAtIsNull(ctx.workspaceId()).stream()
                .sorted(Comparator.comparing(Channel::getName, String.CASE_INSENSITIVE_ORDER))
                .map(c -> {
                    List<ChannelMembership> ms = channelMemberships.findByChannelId(c.getId());
                    List<UserRef> managers = users.findAllById(ms.stream().filter(m -> m.getRole() == ChannelRole.MANAGER)
                                    .map(ChannelMembership::getUserId).toList()).stream()
                            .map(u -> new UserRef(u.getId(), u.getDisplayName()))
                            .sorted(Comparator.comparing(UserRef::displayName, String.CASE_INSENSITIVE_ORDER)).toList();
                    boolean member = ms.stream().anyMatch(m -> m.getUserId().equals(ctx.userId()));
                    return new OversightChannel(c.getId(), c.getName(), c.getDescription(), c.getVisibility(), ms.size(),
                            managers, c.isArchived(), c.getArchivedAt(), member);
                }).toList());
    }
}
