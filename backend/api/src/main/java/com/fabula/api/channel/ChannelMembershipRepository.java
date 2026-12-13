package com.fabula.api.channel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ChannelMembershipRepository extends JpaRepository<ChannelMembership, UUID> {
    Optional<ChannelMembership> findByChannelIdAndUserId(UUID channelId, UUID userId);

    long countByChannelId(UUID channelId);

    List<ChannelMembership> findByChannelId(UUID channelId);

    List<ChannelMembership> findByUserId(UUID userId);

    @Query("select m.userId from ChannelMembership m where m.channelId = :channelId")
    List<UUID> memberIds(UUID channelId);

    /** Managers of the channel whose workspace membership is active (BR-03). */
    @Query("""
            select count(m) from ChannelMembership m, WorkspaceMembership w
            where m.channelId = :channelId and m.role = com.fabula.api.channel.ChannelRole.MANAGER
              and w.userId = m.userId and w.workspaceId = :workspaceId
              and w.status = com.fabula.api.workspace.MembershipStatus.ACTIVE""")
    long activeManagerCount(UUID channelId, UUID workspaceId);
}
