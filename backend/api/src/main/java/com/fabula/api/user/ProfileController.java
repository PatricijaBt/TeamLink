package com.fabula.api.user;

import com.fabula.api.auth.AuthContext;
import com.fabula.api.auth.AuthService;
import com.fabula.api.auth.CurrentUser;
import com.fabula.api.auth.SessionRepository;
import com.fabula.api.common.ApiException;
import com.fabula.api.common.StrongPassword;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** FR-AUTH-05: profile and password change. The email cannot be changed (BR-19). */
@RestController
@RequestMapping("/api/v1/me")
@Tag(name = "Profile")
public class ProfileController {
    private final UserRepository users;
    private final SessionRepository sessions;
    private final AuthService auth;
    private final PasswordEncoder passwords;

    public ProfileController(UserRepository users, SessionRepository sessions, AuthService auth, PasswordEncoder passwords) {
        this.users = users;
        this.sessions = sessions;
        this.auth = auth;
        this.passwords = passwords;
    }

    public record Profile(UUID id, String email, String displayName, Instant createdAt) {
        static Profile of(User u) {
            return new Profile(u.getId(), u.getEmail(), u.getDisplayName(), u.getCreatedAt());
        }
    }

    public record UpdateProfile(@NotBlank @Size(max = 100) String displayName) {}

    public record ChangePassword(@NotBlank String currentPassword, @NotNull @StrongPassword String newPassword) {}

    @GetMapping
    @Operation(summary = "Get my profile")
    public Profile get() {
        return Profile.of(users.findById(CurrentUser.get().userId()).orElseThrow());
    }

    @PatchMapping
    @Transactional
    @Operation(summary = "Edit my display name. The email cannot be changed.")
    public Profile update(@Valid @RequestBody UpdateProfile req) {
        User u = users.findById(CurrentUser.get().userId()).orElseThrow();
        u.setDisplayName(req.displayName().trim());
        return Profile.of(users.save(u));
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    @Operation(summary = "Change my password with the current one; all my other sessions end")
    public void changePassword(@Valid @RequestBody ChangePassword req) {
        AuthContext ctx = CurrentUser.get();
        User u = users.findById(ctx.userId()).orElseThrow();
        if (!passwords.matches(req.currentPassword(), u.getPasswordHash())) {
            throw ApiException.validation("currentPassword", "Current password is incorrect");
        }
        u.setPasswordHash(passwords.encode(req.newPassword()));
        users.save(u);
        auth.revoke(sessions.findByUserIdAndRevokedAtIsNull(u.getId()).stream()
                .filter(s -> !s.getId().equals(ctx.sessionId())).toList());
    }
}
