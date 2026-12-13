package com.fabula.api.channel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ChannelRepository extends JpaRepository<Channel, UUID> {
    Optional<Channel> findByIdAndWorkspaceIdAndDeletedAtIsNull(UUID id, UUID workspaceId);

    boolean existsByWorkspaceIdAndDeletedAtIsNullAndNameIgnoreCase(UUID workspaceId, String name);

    boolean existsByWorkspaceIdAndDeletedAtIsNullAndNameIgnoreCaseAndIdNot(UUID workspaceId, String name, UUID id);

    long countByWorkspaceIdAndCreatedByUserIdAndDeletedAtIsNull(UUID workspaceId, UUID userId);

    @Query("""
            select c from Channel c
            where c.workspaceId = :workspaceId and c.deletedAt is null and c.archivedAt is null
              and c.visibility = com.fabula.api.channel.ChannelVisibility.PUBLIC
              and (:q is null or lower(c.name) like lower(concat('%', cast(:q as string), '%')))""")
    List<Channel> browse(UUID workspaceId, String q);

    @Query("""
            select c from Channel c join ChannelMembership m on m.channelId = c.id
            where m.userId = :userId and c.workspaceId = :workspaceId and c.deletedAt is null""")
    List<Channel> findMine(UUID workspaceId, UUID userId);

    List<Channel> findByWorkspaceIdAndDeletedAtIsNull(UUID workspaceId);
}
