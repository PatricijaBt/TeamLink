package com.fabula.api.workspace;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkspaceMembershipRepository extends JpaRepository<WorkspaceMembership, UUID> {
    Optional<WorkspaceMembership> findByWorkspaceIdAndUserId(UUID workspaceId, UUID userId);

    List<WorkspaceMembership> findByUserIdAndStatus(UUID userId, MembershipStatus status);

    List<WorkspaceMembership> findByWorkspaceIdAndStatus(UUID workspaceId, MembershipStatus status);

    List<WorkspaceMembership> findByWorkspaceId(UUID workspaceId);
}
