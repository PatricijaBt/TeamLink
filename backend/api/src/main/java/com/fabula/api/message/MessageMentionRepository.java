package com.fabula.api.message;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageMentionRepository extends JpaRepository<MessageMention, MessageMention.Key> {
}
