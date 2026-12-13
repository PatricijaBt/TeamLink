package com.fabula.api.user;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "app_user")
@Getter
@Setter
@NoArgsConstructor
public class User {
    @Id private UUID id = UUID.randomUUID();
    /** Lower-case, globally unique and never changed (BR-19). */
    private String email;
    private String displayName;
    private String passwordHash;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();
    private Instant lockedUntil;
    private int failedLoginCount;

    @PreUpdate
    void touch() { updatedAt = Instant.now(); }
}
