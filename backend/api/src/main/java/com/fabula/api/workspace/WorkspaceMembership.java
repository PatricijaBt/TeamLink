package com.fabula.api.workspace;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "workspace_membership")
@Getter
@Setter
@NoArgsConstructor
public class WorkspaceMembership {
    @Id private UUID id = UUID.randomUUID();
    private UUID workspaceId;
    private UUID userId;
    @Enumerated(EnumType.STRING) private WorkspaceRole role = WorkspaceRole.MEMBER;
    @Enumerated(EnumType.STRING) private MembershipStatus status = MembershipStatus.ACTIVE;
    private Instant joinedAt = Instant.now();
    private Instant deactivatedAt;

    public boolean isActive() { return status == MembershipStatus.ACTIVE; }
}
