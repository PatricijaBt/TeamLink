package com.fabula.api.auth;

import com.fabula.api.auth.AuthDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth")
public class AuthController {
    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/register-workspace")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a workspace together with its first administrator account (FR-AUTH-02)")
    public SessionResponse registerWorkspace(@Valid @RequestBody RegisterWorkspaceRequest req) {
        return auth.registerWorkspace(req);
    }

    @PostMapping("/login")
    @Operation(summary = "Log in with email and password (FR-AUTH-03)",
            description = "If the user belongs to one workspace (or workspaceId is given) a session is returned. Otherwise "
                    + "status is WORKSPACE_SELECTION_REQUIRED with a 5-minute loginTicket for POST /auth/select-workspace. "
                    + "After 5 failed attempts login is blocked for 10 minutes (423).")
    public LoginResponse login(@Valid @RequestBody LoginRequest req) {
        return auth.login(req);
    }

    @PostMapping("/select-workspace")
    @Operation(summary = "Exchange a login ticket for a session in the chosen workspace")
    public SessionResponse selectWorkspace(@Valid @RequestBody SelectWorkspaceRequest req) {
        return auth.selectWorkspace(req);
    }

    @GetMapping("/session")
    @Operation(summary = "The current session: user, workspace and role")
    public CurrentSession session() {
        return auth.current(CurrentUser.get());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "End the current session; sessions on other devices stay active (FR-AUTH-04)")
    public void logout() {
        auth.logout(CurrentUser.get());
    }
}
