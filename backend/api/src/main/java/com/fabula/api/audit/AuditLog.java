package com.fabula.api.audit;

import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Appends entries to the workspace audit log (FR-ADM-07). */
@Component
public class AuditLog {
    private final AuditEventRepository events;

    public AuditLog(AuditEventRepository events) {
        this.events = events;
    }

    public void record(UUID workspaceId, UUID actorUserId, AuditAction action, AuditTargetType targetType,
            UUID targetId, UUID targetUserId, Map<String, ?> details) {
        AuditEvent e = new AuditEvent();
        e.setWorkspaceId(workspaceId);
        e.setActorUserId(actorUserId);
        e.setAction(action);
        e.setTargetType(targetType);
        e.setTargetId(targetId);
        e.setTargetUserId(targetUserId);
        e.setDetails(details == null ? null : com.fabula.api.common.JsonText.write(details));
        events.save(e);
    }
}
