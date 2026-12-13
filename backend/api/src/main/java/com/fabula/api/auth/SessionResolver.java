package com.fabula.api.auth;

import com.fabula.api.common.Tokens;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates session tokens (system description 4.2): the token's SHA-256 is looked up, the session
 * must be neither expired nor revoked, and the workspace membership must still be active.
 * A valid request extends the expiry to 12 h after the last activity (written at most once a minute).
 */
@Component
public class SessionResolver {
    public static final Duration SESSION_TTL = Duration.ofHours(12);
    private static final Duration ACTIVITY_WRITE_INTERVAL = Duration.ofMinutes(1);

    private final SessionRepository sessions;
    private final UserRepository users;
    private final WorkspaceMembershipRepository memberships;

    public SessionResolver(SessionRepository sessions, UserRepository users, WorkspaceMembershipRepository memberships) {
        this.sessions = sessions;
        this.users = users;
        this.memberships = memberships;
    }

    @Transactional
    public Optional<AuthContext> resolve(String token) {
        Instant now = Instant.now();
        return sessions.findByTokenHash(Tokens.sha256(token))
                .filter(s -> s.getRevokedAt() == null && s.getExpiresAt().isAfter(now))
                .flatMap(s -> memberships.findByWorkspaceIdAndUserId(s.getWorkspaceId(), s.getUserId())
                        .filter(m -> m.isActive())
                        .flatMap(m -> users.findById(s.getUserId()).map(u -> {
                            if (Duration.between(s.getLastActivityAt(), now).compareTo(ACTIVITY_WRITE_INTERVAL) >= 0) {
                                s.setLastActivityAt(now);
                                s.setExpiresAt(now.plus(SESSION_TTL));
                                sessions.save(s);
                            }
                            return new AuthContext(s.getId(), u.getId(), s.getWorkspaceId(), m.getRole(),
                                    s.getClientType(), u.getEmail(), u.getDisplayName());
                        })));
    }
}
