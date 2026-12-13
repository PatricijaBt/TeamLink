package com.fabula.api.notification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    Optional<Notification> findByIdAndWorkspaceIdAndRecipientUserId(UUID id, UUID workspaceId, UUID recipientUserId);

    /** Newest first; entries older than {@code since} are not shown. */
    @Query("""
            SELECT n FROM Notification n
            WHERE n.workspaceId = :ws AND n.recipientUserId = :user AND n.createdAt >= :since
              AND (CAST(:beforeAt AS timestamp) IS NULL OR n.createdAt < :beforeAt
                   OR (n.createdAt = :beforeAt AND n.id < :beforeId))
            ORDER BY n.createdAt DESC, n.id DESC""")
    List<Notification> page(@Param("ws") UUID workspaceId, @Param("user") UUID userId, @Param("since") Instant since,
            @Param("beforeAt") Instant beforeAt, @Param("beforeId") UUID beforeId, Limit limit);

    long countByWorkspaceIdAndRecipientUserIdAndReadAtIsNullAndCreatedAtGreaterThanEqual(
            UUID workspaceId, UUID recipientUserId, Instant since);

    @Query("""
            SELECT n.id FROM Notification n
            WHERE n.workspaceId = :ws AND n.recipientUserId = :user AND n.readAt IS NULL""")
    List<UUID> unreadIds(@Param("ws") UUID workspaceId, @Param("user") UUID userId);

    @Modifying
    @Query("""
            UPDATE Notification n SET n.readAt = :at
            WHERE n.workspaceId = :ws AND n.recipientUserId = :user AND n.readAt IS NULL AND n.id IN :ids""")
    int markRead(@Param("ws") UUID workspaceId, @Param("user") UUID userId, @Param("ids") List<UUID> ids, @Param("at") Instant at);

    @Modifying
    @Query("DELETE FROM Notification n WHERE n.createdAt < :before")
    int deleteOlderThan(@Param("before") Instant before);
}
