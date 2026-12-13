package com.fabula.api.auth;

import com.fabula.api.workspace.WorkspaceRole;
import java.util.UUID;

/** The authenticated session behind a request. */
public record AuthContext(
        UUID sessionId,
        UUID userId,
        UUID workspaceId,
        WorkspaceRole role,
        ClientType clientType,
        String email,
        String displayName) {

    public boolean isAdmin() {
        return role == WorkspaceRole.ADMINISTRATOR;
    }
}
