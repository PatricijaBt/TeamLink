package com.fabula.api.invitation;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "invitation")
@Getter
@Setter
@NoArgsConstructor
public class Invitation {
    @Id private UUID id = UUID.randomUUID();
    private UUID workspaceId;
    private UUID createdByUserId;
    @Enumerated(EnumType.STRING) private InvitationType type = InvitationType.INDIVIDUAL;
    private String email;
    private String tokenHash;
    private Instant expiresAt;
    private UUID usedByUserId;
    private Instant usedAt;
    private Instant revokedAt;
    private Instant createdAt = Instant.now();
}
