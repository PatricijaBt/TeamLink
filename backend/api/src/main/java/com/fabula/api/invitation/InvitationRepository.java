package com.fabula.api.invitation;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface InvitationRepository extends JpaRepository<Invitation, UUID> {
    Optional<Invitation> findByTokenHash(String tokenHash);

    boolean existsByWorkspaceIdAndEmailAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfter(UUID workspaceId, String email, Instant now);

    /** Consumes the invitation only if it is still unused; returns 1 on success. */
    @Modifying
    @Query("update Invitation i set i.usedAt = :now, i.usedByUserId = :userId where i.id = :id and i.usedAt is null and i.revokedAt is null")
    int consume(UUID id, UUID userId, Instant now);
}
