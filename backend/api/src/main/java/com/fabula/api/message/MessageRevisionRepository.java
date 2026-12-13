package com.fabula.api.message;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRevisionRepository extends JpaRepository<MessageRevision, UUID> {
}
