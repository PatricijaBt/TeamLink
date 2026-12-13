package com.fabula.api.auth;

import com.fabula.api.common.ApiException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Access to the authenticated session of the current request. */
public final class CurrentUser {
    private CurrentUser() {}

    public static AuthContext get() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a != null && a.getPrincipal() instanceof AuthContext ctx) return ctx;
        throw ApiException.unauthorized("UNAUTHORIZED", "Authentication required");
    }

    /** Throws 403 unless the current user's workspace role has the permission. */
    public static AuthContext require(Permission permission) {
        AuthContext ctx = get();
        if (!Permission.has(ctx.role(), permission)) throw ApiException.forbidden();
        return ctx;
    }

    /** Workspace Administrator functions are available only in the web client (BR-20). */
    public static AuthContext requireAdminOnWeb(Permission permission) {
        AuthContext ctx = require(permission);
        if (ctx.clientType() != ClientType.WEB) {
            throw ApiException.forbidden("WEB_CLIENT_ONLY", "Administrator functions are available only in the web client");
        }
        return ctx;
    }
}
