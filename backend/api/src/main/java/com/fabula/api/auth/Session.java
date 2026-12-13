package com.fabula.api.auth;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "auth_session")
@Getter
@Setter
@NoArgsConstructor
public class Session {
    @Id private UUID id = UUID.randomUUID();
    private UUID userId;
    private UUID workspaceId;
    /** SHA-256 of the bearer token; the token itself is never stored. */
    private String tokenHash;
    @Enumerated(EnumType.STRING) private ClientType clientType = ClientType.WEB;
    private Instant lastActivityAt = Instant.now();
    private Instant expiresAt;
    private Instant revokedAt;
    private Instant createdAt = Instant.now();
}
