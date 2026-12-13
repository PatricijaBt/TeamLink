package com.fabula.api.message;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface MessageMentionRepository extends JpaRepository<MessageMention, MessageMention.Key> {
    List<MessageMention> findByMessageIdIn(Collection<UUID> messageIds);

    @Modifying
    @Query("delete from MessageMention m where m.messageId = :messageId")
    void deleteByMessageId(UUID messageId);
}
