package com.fabula.api.auth;

import com.fabula.api.auth.AuthDtos.*;
import com.fabula.api.common.ApiException;
import com.fabula.api.common.Tokens;
import com.fabula.api.realtime.RealtimePublisher;
import com.fabula.api.user.User;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    public static final int MAX_FAILED_LOGINS = 5; // BR-21
    public static final Duration LOCK_DURATION = Duration.ofMinutes(10);
    private static final String INVALID_CREDENTIALS = "Invalid email or password";

    private final UserRepository users;
    private final WorkspaceRepository workspaces;
    private final WorkspaceSettingsRepository settings;
    private final WorkspaceMembershipRepository memberships;
    private final SessionRepository sessions;
    private final PasswordEncoder passwords;
    private final LoginTickets tickets;
    private final RealtimePublisher realtime;
    private final String dummyHash;

    public AuthService(UserRepository users, WorkspaceRepository workspaces, WorkspaceSettingsRepository settings,
            WorkspaceMembershipRepository memberships, SessionRepository sessions, PasswordEncoder passwords,
            LoginTickets tickets, RealtimePublisher realtime) {
        this.users = users;
        this.workspaces = workspaces;
        this.settings = settings;
        this.memberships = memberships;
        this.sessions = sessions;
        this.passwords = passwords;
        this.tickets = tickets;
        this.realtime = realtime;
        this.dummyHash = passwords.encode("dummy-password-for-timing-1");
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    // ---------- sessions ----------

    /** Creates a session with a random 256-bit token; only its SHA-256 is stored. Returns the token. */
    public String createSession(UUID userId, UUID workspaceId, ClientType clientType) {
        String token = Tokens.random(32);
        Session s = new Session();
        s.setUserId(userId);
        s.setWorkspaceId(workspaceId);
        s.setClientType(clientType == null ? ClientType.WEB : clientType);
        s.setTokenHash(Tokens.sha256(token));
        s.setExpiresAt(Instant.now().plus(SessionResolver.SESSION_TTL));
        sessions.save(s);
        return token;
    }

    public SessionResponse sessionResponse(String token) {
        Session s = sessions.findByTokenHash(Tokens.sha256(token)).orElseThrow();
        User u = users.findById(s.getUserId()).orElseThrow();
        Workspace w = workspaces.findById(s.getWorkspaceId()).orElseThrow();
        WorkspaceMembership m = memberships.findByWorkspaceIdAndUserId(w.getId(), u.getId()).orElseThrow();
        return new SessionResponse(token, s.getExpiresAt(),
                new UserSummary(u.getId(), u.getEmail(), u.getDisplayName()),
                new WorkspaceSummary(w.getId(), w.getName(), m.getRole()));
    }

    /** Revokes the given active sessions and tells the Socket Service to close their connections. */
    @Transactional
    public void revoke(List<Session> toRevoke) {
        Instant now = Instant.now();
        List<Session> active = toRevoke.stream().filter(s -> s.getRevokedAt() == null).toList();
        active.forEach(s -> s.setRevokedAt(now));
        sessions.saveAll(active);
        realtime.sessionsRevoked(active.stream().map(Session::getId).toList());
    }

    @Transactional
    public void logout(AuthContext ctx) {
        revoke(sessions.findAllById(List.of(ctx.sessionId())));
    }

    // ---------- FR-AUTH-02 workspace registration ----------

    @Transactional
    public SessionResponse registerWorkspace(RegisterWorkspaceRequest req) {
        String email = normalizeEmail(req.email());
        if (users.findByEmail(email).isPresent()) {
            throw ApiException.conflict("EMAIL_ALREADY_REGISTERED", "An account with this email already exists. Log in instead.");
        }
        try {
            // Workspace, account, administrator membership and settings are created together or not at all.
            User u = new User();
            u.setEmail(email);
            u.setDisplayName(req.displayName().trim());
            u.setPasswordHash(passwords.encode(req.password()));
            users.saveAndFlush(u);

            Workspace w = new Workspace();
            w.setName(req.workspaceName().trim());
            w.setCreatedByUserId(u.getId());
            workspaces.save(w);

            WorkspaceSettings s = new WorkspaceSettings();
            s.setWorkspaceId(w.getId());
            settings.save(s);

            WorkspaceMembership m = new WorkspaceMembership();
            m.setWorkspaceId(w.getId());
            m.setUserId(u.getId());
            m.setRole(WorkspaceRole.ADMINISTRATOR);
            memberships.save(m);

            return sessionResponse(createSession(u.getId(), w.getId(), req.clientType()));
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("EMAIL_ALREADY_REGISTERED", "An account with this email already exists. Log in instead.");
        }
    }

    // ---------- FR-AUTH-03 login ----------

    /**
     * Checks email and password with the lockout rule (BR-21). Unknown email and wrong password
     * produce the same error. Runs in its own transaction so failed attempts are always counted.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public User checkCredentials(String rawEmail, String password) {
        String email = normalizeEmail(rawEmail);
        User user = users.findByEmail(email).orElse(null);
        if (user == null) {
            passwords.matches(password, dummyHash); // same timing as a wrong password
            throw ApiException.unauthorized("INVALID_CREDENTIALS", INVALID_CREDENTIALS);
        }
        Instant now = Instant.now();
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) throw locked(user.getLockedUntil());
        if (!passwords.matches(password, user.getPasswordHash())) {
            int failed = user.getFailedLoginCount() + 1;
            if (failed >= MAX_FAILED_LOGINS) {
                user.setFailedLoginCount(0);
                user.setLockedUntil(now.plus(LOCK_DURATION));
                users.save(user);
                throw locked(user.getLockedUntil());
            }
            user.setFailedLoginCount(failed);
            users.save(user);
            throw ApiException.unauthorized("INVALID_CREDENTIALS", INVALID_CREDENTIALS);
        }
        if (user.getFailedLoginCount() != 0 || user.getLockedUntil() != null) {
            user.setFailedLoginCount(0);
            user.setLockedUntil(null);
            users.save(user);
        }
        return user;
    }

    private static ApiException locked(Instant until) {
        long minutes = Math.max(1, (Duration.between(Instant.now(), until).toSeconds() + 59) / 60);
        return ApiException.locked("Too many failed attempts. Try again in " + minutes + " minute(s).");
    }

    public List<WorkspaceSummary> activeWorkspaces(UUID userId) {
        return memberships.findByUserIdAndStatus(userId, MembershipStatus.ACTIVE).stream()
                .map(m -> {
                    Workspace w = workspaces.findById(m.getWorkspaceId()).orElseThrow();
                    return new WorkspaceSummary(w.getId(), w.getName(), m.getRole());
                })
                .sorted(Comparator.comparing(WorkspaceSummary::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional(noRollbackFor = ApiException.class)
    public LoginResponse login(LoginRequest req) {
        User user = checkCredentials(req.email(), req.password());
        List<WorkspaceSummary> list = activeWorkspaces(user.getId());
        if (list.isEmpty()) {
            throw ApiException.forbidden("NO_ACTIVE_WORKSPACE", "Your account is not an active member of any workspace");
        }
        UUID requested = req.workspaceId();
        if (requested != null && list.stream().noneMatch(w -> w.id().equals(requested))) {
            throw ApiException.forbidden("NOT_A_MEMBER", "You are not an active member of this workspace");
        }
        UUID workspaceId = requested != null ? requested : (list.size() == 1 ? list.get(0).id() : null);
        if (workspaceId == null) {
            return new LoginResponse(LoginStatus.WORKSPACE_SELECTION_REQUIRED, null,
                    tickets.issue(user.getId(), req.clientType() == null ? ClientType.WEB : req.clientType()), list);
        }
        String token = createSession(user.getId(), workspaceId, req.clientType());
        return new LoginResponse(LoginStatus.AUTHENTICATED, sessionResponse(token), null, null);
    }

    @Transactional
    public SessionResponse selectWorkspace(SelectWorkspaceRequest req) {
        LoginTickets.Ticket t = tickets.verify(req.loginTicket())
                .orElseThrow(() -> ApiException.unauthorized("LOGIN_TICKET_INVALID", "Login ticket is invalid or expired"));
        WorkspaceMembership m = memberships.findByWorkspaceIdAndUserId(req.workspaceId(), t.userId())
                .filter(WorkspaceMembership::isActive)
                .orElseThrow(() -> ApiException.forbidden("NOT_A_MEMBER", "You are not an active member of this workspace"));
        return sessionResponse(createSession(t.userId(), m.getWorkspaceId(), t.clientType()));
    }

    public CurrentSession current(AuthContext ctx) {
        Workspace w = workspaces.findById(ctx.workspaceId()).orElseThrow();
        return new CurrentSession(ctx.sessionId(), new UserSummary(ctx.userId(), ctx.email(), ctx.displayName()),
                new WorkspaceSummary(w.getId(), w.getName(), ctx.role()), ctx.clientType());
    }
}
