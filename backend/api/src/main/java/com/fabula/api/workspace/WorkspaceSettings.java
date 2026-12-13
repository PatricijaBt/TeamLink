package com.fabula.api.workspace;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "workspace_settings")
@Getter
@Setter
@NoArgsConstructor
public class WorkspaceSettings {
    public static final int DEFAULT_AUDIT_RETENTION_DAYS = 90;

    @Id private UUID workspaceId;
    private int auditRetentionDays = DEFAULT_AUDIT_RETENTION_DAYS;
    private Integer maxChannelsPerUser;
    private Instant updatedAt = Instant.now();

    @PreUpdate
    void touch() { updatedAt = Instant.now(); }
}
