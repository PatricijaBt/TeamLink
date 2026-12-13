package com.fabula.api.notification;

import com.fabula.api.realtime.Audience;
import com.fabula.api.realtime.RealtimeEvent;
import com.fabula.api.realtime.RealtimePublisher;
import com.fabula.api.workspace.MembershipStatus;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Creates notification-center entries (FR-NOT-02) and pushes them to online users.
 * Deactivated users receive no notifications (BR-09); the actor is not notified about their own action.
 */
@Component
public class Notifier {
    private final NotificationRepository notifications;
    private final WorkspaceMembershipRepository memberships;
    private final RealtimePublisher realtime;

    public Notifier(NotificationRepository notifications, WorkspaceMembershipRepository memberships, RealtimePublisher realtime) {
        this.notifications = notifications;
        this.memberships = memberships;
        this.realtime = realtime;
    }

    public void notify(UUID workspaceId, Collection<UUID> recipients, UUID actorUserId, UUID channelId,
            NotificationType type, String text) {
        Set<UUID> ids = new LinkedHashSet<>(recipients);
        ids.remove(actorUserId);
        for (UUID userId : ids) {
            boolean active = memberships.findByWorkspaceIdAndUserId(workspaceId, userId)
                    .map(m -> m.getStatus() == MembershipStatus.ACTIVE).orElse(false);
            if (!active) continue;
            Notification n = new Notification();
            n.setWorkspaceId(workspaceId);
            n.setRecipientUserId(userId);
            n.setActorUserId(actorUserId);
            n.setChannelId(channelId);
            n.setType(type);
            n.setText(text);
            notifications.save(n);
            realtime.publish(RealtimeEvent.of("notification.created", workspaceId, channelId, NotificationDto.of(n)),
                    new Audience.Users(List.of(userId)));
        }
    }
}
