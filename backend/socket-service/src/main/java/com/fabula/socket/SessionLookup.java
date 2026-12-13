package com.fabula.socket;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Checks session tokens the same way the API does (system description 4.2): the SHA-256 of the
 * token must match a session that is neither expired nor revoked, and the user's workspace
 * membership must be active. Opening a connection counts as a request and slides the expiry.
 */
@Component
public class SessionLookup {
    static final Duration SESSION_TTL = Duration.ofHours(12);
    static final Duration ACTIVITY_WRITE_INTERVAL = Duration.ofMinutes(1);

    public record Principal(UUID sessionId, UUID userId, UUID workspaceId) {}

    private final JdbcClient jdbc;

    public SessionLookup(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public Optional<Principal> authenticate(String token) {
        if (token == null || token.isBlank()) return Optional.empty();
        Optional<Principal> p = jdbc.sql("""
                        SELECT s.id, s.user_id, s.workspace_id FROM auth_session s
                        JOIN workspace_membership m ON m.workspace_id = s.workspace_id AND m.user_id = s.user_id
                        WHERE s.token_hash = ? AND s.revoked_at IS NULL AND s.expires_at > now() AND m.status = 'ACTIVE'""")
                .param(sha256(token))
                .query((rs, i) -> new Principal(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class)))
                .optional();
        p.ifPresent(x -> {
            Instant now = Instant.now();
            jdbc.sql("""
                    UPDATE auth_session SET last_activity_at = ?, expires_at = ?
                    WHERE id = ? AND last_activity_at <= ?""")
                    .params(java.sql.Timestamp.from(now), java.sql.Timestamp.from(now.plus(SESSION_TTL)), x.sessionId(),
                            java.sql.Timestamp.from(now.minus(ACTIVITY_WRITE_INTERVAL)))
                    .update();
        });
        return p;
    }

    /** The given sessions that are still valid. */
    public Set<UUID> stillValid(Collection<UUID> sessionIds) {
        if (sessionIds.isEmpty()) return Set.of();
        List<UUID> ok = jdbc.sql("""
                        SELECT s.id FROM auth_session s
                        JOIN workspace_membership m ON m.workspace_id = s.workspace_id AND m.user_id = s.user_id
                        WHERE s.id IN (:ids) AND s.revoked_at IS NULL AND s.expires_at > now() AND m.status = 'ACTIVE'""")
                .param("ids", sessionIds).query(UUID.class).list();
        return new HashSet<>(ok);
    }

    /** Latest API activity of the user in the workspace, over all their valid sessions. */
    public Optional<Instant> lastActivity(UUID userId, UUID workspaceId) {
        return jdbc.sql("""
                        SELECT max(last_activity_at) FROM auth_session
                        WHERE user_id = ? AND workspace_id = ? AND revoked_at IS NULL AND expires_at > now()""")
                .params(userId, workspaceId)
                .query((rs, i) -> rs.getTimestamp(1)).optional().map(t -> t == null ? null : t.toInstant());
    }
}
