package com.fabula.api.channel;

import com.fabula.api.auth.AuthContext;
import com.fabula.api.common.ApiException;

/**
 * What the current user may do in a channel.
 *
 * @param ghost     administrator viewing a channel they are not a member of (FR-ADM-09)
 * @param canManage Channel Manager rights: managers, and administrators (also in ghost mode)
 * @param canRead   history and members: members, and administrators in ghost mode (BR-04)
 */
public record ChannelAccess(Channel channel, ChannelMembership membership, boolean member, boolean manager,
        boolean admin, boolean ghost, boolean canManage, boolean canRead) {

    static ChannelAccess of(AuthContext ctx, Channel channel, ChannelMembership membership) {
        boolean member = membership != null;
        boolean manager = member && membership.getRole() == ChannelRole.MANAGER;
        // Administrator channel oversight is a web-only function (FR-ADM-09, BR-20).
        boolean admin = ctx.isAdmin() && ctx.clientType() == com.fabula.api.auth.ClientType.WEB;
        return new ChannelAccess(channel, membership, member, manager, admin, admin && !member, manager || admin, member || admin);
    }

    public ChannelAccess requireRead() {
        if (!canRead) throw ApiException.forbidden("NOT_CHANNEL_MEMBER", "Join the channel to read its messages");
        return this;
    }

    public ChannelAccess requireManage() {
        if (!canManage) throw ApiException.forbidden("NOT_CHANNEL_MANAGER", "Only Channel Managers and administrators can do this");
        return this;
    }

    public ChannelAccess requireNotArchived() {
        if (channel.isArchived()) throw ApiException.conflict("CHANNEL_ARCHIVED", "The channel is archived and read-only");
        return this;
    }
}
