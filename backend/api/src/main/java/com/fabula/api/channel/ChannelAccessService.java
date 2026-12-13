package com.fabula.api.channel;

import com.fabula.api.auth.AuthContext;
import com.fabula.api.common.ApiException;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class ChannelAccessService {
    private final ChannelRepository channels;
    private final ChannelMembershipRepository memberships;

    public ChannelAccessService(ChannelRepository channels, ChannelMembershipRepository memberships) {
        this.channels = channels;
        this.memberships = memberships;
    }

    /**
     * Loads a non-deleted channel of the session's workspace. Private channels the user cannot
     * see are reported as 404 (BR-02).
     */
    public ChannelAccess access(AuthContext ctx, UUID channelId) {
        Channel c = channels.findByIdAndWorkspaceIdAndDeletedAtIsNull(channelId, ctx.workspaceId())
                .orElseThrow(ChannelAccessService::notFound);
        ChannelMembership m = memberships.findByChannelIdAndUserId(channelId, ctx.userId()).orElse(null);
        ChannelAccess a = ChannelAccess.of(ctx, c, m);
        if (!a.member() && !a.admin() && c.getVisibility() == ChannelVisibility.PRIVATE) throw notFound();
        return a;
    }

    private static ApiException notFound() {
        return ApiException.notFound("CHANNEL_NOT_FOUND", "Channel not found");
    }
}
