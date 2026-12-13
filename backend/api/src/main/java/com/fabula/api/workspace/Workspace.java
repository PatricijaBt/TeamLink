package com.fabula.api.workspace;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "workspace")
@Getter
@Setter
@NoArgsConstructor
public class Workspace {
    @Id private UUID id = UUID.randomUUID();
    private String name;
    private UUID createdByUserId;
    private Instant createdAt = Instant.now();
}
