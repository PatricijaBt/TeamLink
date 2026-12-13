package com.fabula.api.auth;

import com.fabula.api.common.ErrorBody;
import com.fabula.api.common.JsonErrors;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Reads "Authorization: Bearer &lt;token&gt;", resolves the session and puts its {@link AuthContext}
 * into the security context. Also enforces that the workspace in the path matches the session
 * workspace (403 WORKSPACE_MISMATCH, system description 4.5.1).
 */
public class SessionAuthFilter extends OncePerRequestFilter {
    public static final String INVALID_SESSION_ATTR = "fabula.invalidSession";
    private static final Pattern WORKSPACE_PATH = Pattern.compile("^/api/v1/workspaces/([^/]+)(/.*)?$");

    private final SessionResolver resolver;

    public SessionAuthFilter(SessionResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String header = req.getHeader("Authorization");
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = header.substring(7).trim();
            var ctx = token.isEmpty() ? java.util.Optional.<AuthContext>empty() : resolver.resolve(token);
            if (ctx.isPresent()) {
                AuthContext auth = ctx.get();
                Matcher m = WORKSPACE_PATH.matcher(req.getRequestURI());
                if (m.matches() && !m.group(1).equalsIgnoreCase(auth.workspaceId().toString())) {
                    if (isUuid(m.group(1))) {
                        JsonErrors.write(res, 403, new ErrorBody("WORKSPACE_MISMATCH",
                                "This session belongs to a different workspace"));
                        return;
                    }
                }
                var authentication = new UsernamePasswordAuthenticationToken(auth, null, List.of());
                SecurityContextHolder.getContext().setAuthentication(authentication);
            } else {
                req.setAttribute(INVALID_SESSION_ATTR, true);
            }
        }
        try {
            chain.doFilter(req, res);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static boolean isUuid(String s) {
        try {
            UUID.fromString(s);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
