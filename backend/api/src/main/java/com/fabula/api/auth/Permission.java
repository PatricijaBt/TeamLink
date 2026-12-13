package com.fabula.api.auth;

import com.fabula.api.workspace.WorkspaceRole;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Role-based access control (system description 4.2). Workspace permissions come from the
 * workspace role; channel permissions are checked against the channel role by the channel services.
 */
public enum Permission {
    CHANNEL_CREATE,
    MESSAGE_SEND,
    ORGANIZATION_VIEW_MEMBERS,
    ORGANIZATION_MANAGE_SETTINGS,
    ORGANIZATION_MANAGE_INVITATIONS,
    ORGANIZATION_REMOVE_MEMBERS,
    ORGANIZATION_MANAGE_ROLES,
    ORGANIZATION_VIEW_AUDIT_LOG,
    ORGANIZATION_OVERSEE_CHANNELS; // all-channels view and ghost mode

    private static final Map<WorkspaceRole, Set<Permission>> BY_ROLE = Map.of(
            WorkspaceRole.MEMBER, EnumSet.of(CHANNEL_CREATE, MESSAGE_SEND),
            WorkspaceRole.ADMINISTRATOR, EnumSet.allOf(Permission.class));

    public static boolean has(WorkspaceRole role, Permission permission) {
        return BY_ROLE.get(role).contains(permission);
    }
}
