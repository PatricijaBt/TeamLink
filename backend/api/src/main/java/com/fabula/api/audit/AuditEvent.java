package com.fabula.api.audit;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "audit_event")
@Getter
@Setter
@NoArgsConstructor
public class AuditEvent {
    @Id private UUID id = UUID.randomUUID();
    private UUID workspaceId;
    private UUID actorUserId;
    private UUID targetUserId;
    @Enumerated(EnumType.STRING) private AuditTargetType targetType;
    private UUID targetId;
    @Enumerated(EnumType.STRING) private AuditAction action;
    /** JSON object with extra details. */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    private String details;
    private Instant occurredAt = Instant.now();
}
