package com.fabula.api.invitation;

import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditLog;
import com.fabula.api.audit.AuditTargetType;
import com.fabula.api.auth.AuthDtos.SessionResponse;
import com.fabula.api.auth.AuthService;
import com.fabula.api.auth.ClientType;
import com.fabula.api.common.ApiException;
import com.fabula.api.common.FieldError;
import com.fabula.api.common.StrongPassword;
import com.fabula.api.common.Tokens;
import com.fabula.api.config.AppProperties;
import com.fabula.api.mail.Mailer;
import com.fabula.api.user.User;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.Workspace;
import com.fabula.api.workspace.WorkspaceMembership;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import com.fabula.api.workspace.WorkspaceRepository;
import com.fabula.api.workspace.WorkspaceRole;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InvitationService {
    public static final Duration TTL = Duration.ofDays(7);

    public enum Status { PENDING, USED, EXPIRED, REVOKED }

    public record InvitationCreated(UUID id, String email, Status status, Instant createdAt, Instant expiresAt,
            String token, String inviteUrl, boolean emailSent) {}

    public record InvitationInfo(WorkspaceRef workspace, String email, Instant expiresAt, boolean accountExists) {}

    public record WorkspaceRef(UUID id, String name) {}

    private final InvitationRepository invitations;
    private final UserRepository users;
    private final WorkspaceRepository workspaces;
    private final WorkspaceMembershipRepository memberships;
    private final AuditLog audit;
    private final Mailer mailer;
    private final AppProperties props;
    private final AuthService auth;
    private final PasswordEncoder passwords;

    public InvitationService(InvitationRepository invitations, UserRepository users, WorkspaceRepository workspaces,
            WorkspaceMembershipRepository memberships, AuditLog audit, Mailer mailer, AppProperties props,
            AuthService auth, PasswordEncoder passwords) {
        this.invitations = invitations;
        this.users = users;
        this.workspaces = workspaces;
        this.memberships = memberships;
        this.audit = audit;
        this.mailer = mailer;
        this.props = props;
        this.auth = auth;
        this.passwords = passwords;
    }

    public static Status status(Invitation i) {
        if (i.getUsedAt() != null) return Status.USED;
        if (i.getRevokedAt() != null) return Status.REVOKED;
        if (i.getExpiresAt() != null && !i.getExpiresAt().isAfter(Instant.now())) return Status.EXPIRED;
        return Status.PENDING;
    }

    public String inviteUrl(String token) {
        return props.webAppUrl().replaceAll("/$", "") + "/invite/" + token;
    }

    /** FR-ADM-01 and FR-ADM-11. */
    @Transactional
    public InvitationCreated create(UUID workspaceId, UUID actorUserId, String rawEmail) {
        String email = AuthService.normalizeEmail(rawEmail);
        User existing = users.findByEmail(email).orElse(null);
        if (existing != null && memberships.findByWorkspaceIdAndUserId(workspaceId, existing.getId()).isPresent()) {
            throw ApiException.conflict("ALREADY_MEMBER", "This email already belongs to a member of the workspace");
        }
        Instant now = Instant.now();
        if (invitations.existsByWorkspaceIdAndEmailAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfter(workspaceId, email, now)) {
            throw ApiException.conflict("INVITATION_PENDING", "This email already has a pending invitation");
        }
        String token = Tokens.random(32); // 256 bits (at least 128 required)
        Invitation inv = new Invitation();
        inv.setWorkspaceId(workspaceId);
        inv.setCreatedByUserId(actorUserId);
        inv.setEmail(email);
        inv.setTokenHash(Tokens.sha256(token));
        inv.setExpiresAt(now.plus(TTL));
        invitations.save(inv);
        audit.record(workspaceId, actorUserId, AuditAction.INVITATION_CREATED, AuditTargetType.INVITATION, inv.getId(),
                existing == null ? null : existing.getId(), Map.of("email", email));

        Workspace ws = workspaces.findById(workspaceId).orElseThrow();
        User inviter = users.findById(actorUserId).orElseThrow();
        String url = inviteUrl(token);
        boolean sent = mailer.send(email, "You're invited to join " + ws.getName() + " on Fabula",
                inviter.getDisplayName() + " invited you to join the " + ws.getName() + " workspace on Fabula.\n\n"
                        + "Open this link to join (valid for 7 days, single use):\n" + url + "\n");
        return new InvitationCreated(inv.getId(), email, Status.PENDING, inv.getCreatedAt(), inv.getExpiresAt(), token, url, sent);
    }

    private Invitation usable(String token) {
        Invitation inv = invitations.findByTokenHash(Tokens.sha256(token))
                .orElseThrow(() -> ApiException.notFound("INVITATION_INVALID", "This invitation link is invalid"));
        return switch (status(inv)) {
            case USED -> throw ApiException.conflict("INVITATION_USED", "This invitation link has already been used");
            case EXPIRED -> throw ApiException.conflict("INVITATION_EXPIRED", "This invitation link has expired");
            case REVOKED -> throw ApiException.conflict("INVITATION_REVOKED", "This invitation link has been revoked");
            case PENDING -> inv;
        };
    }

    public InvitationInfo inspect(String token) {
        Invitation inv = usable(token);
        Workspace ws = workspaces.findById(inv.getWorkspaceId()).orElseThrow();
        return new InvitationInfo(new WorkspaceRef(ws.getId(), ws.getName()), inv.getEmail(), inv.getExpiresAt(),
                users.findByEmail(inv.getEmail()).isPresent());
    }

    /**
     * FR-AUTH-01: a new person registers with a display name and password; a person who already
     * has an account authenticates instead. Membership and invitation consumption happen atomically.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public SessionResponse accept(String token, String displayName, String password, ClientType clientType) {
        Invitation inv = usable(token);
        User user = users.findByEmail(inv.getEmail()).orElse(null);
        if (user != null) {
            user = auth.checkCredentials(inv.getEmail(), password);
        } else {
            List<FieldError> errors = new ArrayList<>();
            if (displayName == null || displayName.isBlank()) errors.add(new FieldError("displayName", "Display name is required"));
            else if (displayName.trim().length() > 100) errors.add(new FieldError("displayName", "Display name can be at most 100 characters"));
            if (!StrongPassword.Validator.isStrong(password)) {
                errors.add(new FieldError("password", "Password must be at least 10 characters and contain a letter and a digit"));
            }
            if (!errors.isEmpty()) throw ApiException.validation(errors);
        }
        return consumeAndJoin(inv, user, displayName, password, clientType);
    }

    private SessionResponse consumeAndJoin(Invitation inv, User existing, String displayName, String password, ClientType clientType) {
        User user = existing;
        if (user == null) {
            user = new User();
            user.setEmail(inv.getEmail());
            user.setDisplayName(displayName.trim());
            user.setPasswordHash(passwords.encode(password));
            users.saveAndFlush(user);
        }
        if (memberships.findByWorkspaceIdAndUserId(inv.getWorkspaceId(), user.getId()).isPresent()) {
            throw ApiException.conflict("ALREADY_MEMBER", "You are already a member of this workspace");
        }
        if (invitations.consume(inv.getId(), user.getId(), Instant.now()) != 1) {
            throw ApiException.conflict("INVITATION_USED", "This invitation link has already been used");
        }
        WorkspaceMembership m = new WorkspaceMembership();
        m.setWorkspaceId(inv.getWorkspaceId());
        m.setUserId(user.getId());
        m.setRole(WorkspaceRole.MEMBER);
        memberships.save(m);
        return auth.sessionResponse(auth.createSession(user.getId(), inv.getWorkspaceId(), clientType));
    }
}
