package com.fabula.api.auth;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionRepository extends JpaRepository<Session, UUID> {
    Optional<Session> findByTokenHash(String tokenHash);

    List<Session> findByUserIdAndRevokedAtIsNull(UUID userId);

    List<Session> findByUserIdAndWorkspaceIdAndRevokedAtIsNull(UUID userId, UUID workspaceId);
}
