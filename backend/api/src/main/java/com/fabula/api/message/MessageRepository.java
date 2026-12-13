package com.fabula.api.message;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRepository extends JpaRepository<Message, UUID> {
    Optional<Message> findByChannelIdAndAuthorUserIdAndClientMessageId(UUID channelId, UUID authorUserId, UUID clientMessageId);

    Optional<Message> findByIdAndChannelId(UUID id, UUID channelId);

    List<Message> findByChannelIdOrderBySeqDesc(UUID channelId, Pageable page);

    List<Message> findByChannelIdAndSeqLessThanOrderBySeqDesc(UUID channelId, long seq, Pageable page);

    List<Message> findByChannelIdAndSeqGreaterThanEqualOrderBySeqAsc(UUID channelId, long seq, Pageable page);

    List<Message> findByChannelIdAndSeqGreaterThanOrderBySeqAsc(UUID channelId, long seq, Pageable page);

    long countByChannelIdAndPinnedAtIsNotNullAndDeletedAtIsNull(UUID channelId);

    List<Message> findByChannelIdAndPinnedAtIsNotNullAndDeletedAtIsNullOrderByPinnedAtDesc(UUID channelId);
}
