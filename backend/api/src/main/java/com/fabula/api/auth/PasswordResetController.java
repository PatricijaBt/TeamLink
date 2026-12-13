package com.fabula.api.auth;

import com.fabula.api.common.ApiException;
import com.fabula.api.common.StrongPassword;
import com.fabula.api.common.Tokens;
import com.fabula.api.config.AppProperties;
import com.fabula.api.mail.Mailer;
import com.fabula.api.user.User;
import com.fabula.api.user.UserRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** FR-AUTH-06: password reset by email. */
@RestController
@RequestMapping("/api/v1/auth/password-reset")
@Tag(name = "Auth")
public class PasswordResetController {
    public static final Duration TTL = Duration.ofMinutes(30);
    private static final String GENERIC = "If an account exists for this email, a password reset link has been sent.";

    private final UserRepository users;
    private final PasswordResetTokenRepository tokens;
    private final SessionRepository sessions;
    private final AuthService auth;
    private final PasswordEncoder passwords;
    private final Mailer mailer;
    private final AppProperties props;

    public PasswordResetController(UserRepository users, PasswordResetTokenRepository tokens, SessionRepository sessions,
            AuthService auth, PasswordEncoder passwords, Mailer mailer, AppProperties props) {
        this.users = users;
        this.tokens = tokens;
        this.sessions = sessions;
        this.auth = auth;
        this.passwords = passwords;
        this.mailer = mailer;
        this.props = props;
    }

    public record ResetRequest(@NotBlank @Email String email) {}

    public record ResetConfirm(@NotBlank String token, @NotNull @StrongPassword String newPassword) {}

    public record Message(String message) {}

    @PostMapping("/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    @Operation(summary = "Request a password reset link; the response is the same for unknown emails")
    public Message request(@Valid @RequestBody ResetRequest req) {
        users.findByEmail(AuthService.normalizeEmail(req.email())).ifPresent(user -> {
            String token = Tokens.random(32);
            PasswordResetToken t = new PasswordResetToken();
            t.setUserId(user.getId());
            t.setTokenHash(Tokens.sha256(token));
            t.setExpiresAt(Instant.now().plus(TTL));
            tokens.save(t);
            String url = props.webAppUrl().replaceAll("/$", "") + "/reset-password/" + token;
            mailer.send(user.getEmail(), "Reset your Fabula password",
                    "Someone asked to reset the password of your Fabula account.\n\n"
                            + "Open this link within 30 minutes to choose a new password:\n" + url + "\n\n"
                            + "If it wasn't you, ignore this email.");
        });
        return new Message(GENERIC);
    }

    @PostMapping("/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    @Operation(summary = "Set a new password with the emailed single-use token; all sessions of the user end")
    public void confirm(@Valid @RequestBody ResetConfirm req) {
        Instant now = Instant.now();
        PasswordResetToken t = tokens.findByTokenHash(Tokens.sha256(req.token()))
                .filter(x -> x.getUsedAt() == null && x.getExpiresAt().isAfter(now))
                .orElseThrow(PasswordResetController::invalid);
        if (tokens.consume(t.getId(), now) != 1) throw invalid();
        User u = users.findById(t.getUserId()).orElseThrow();
        u.setPasswordHash(passwords.encode(req.newPassword()));
        users.save(u);
        auth.revoke(sessions.findByUserIdAndRevokedAtIsNull(u.getId()));
    }

    private static ApiException invalid() {
        return ApiException.badRequest("RESET_TOKEN_INVALID", "This password reset link is invalid or has expired");
    }
}
