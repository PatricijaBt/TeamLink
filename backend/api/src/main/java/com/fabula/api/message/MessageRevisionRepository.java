package com.fabula.api.message;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRevisionRepository extends JpaRepository<MessageRevision, UUID> {
    List<MessageRevision> findByMessageId(UUID messageId);
}
