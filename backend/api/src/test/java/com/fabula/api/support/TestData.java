package com.fabula.api.support;

import com.fabula.api.auth.AuthDtos.SessionResponse;
import com.fabula.api.auth.AuthService;
import com.fabula.api.auth.ClientType;
import com.fabula.api.user.User;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.WorkspaceMembership;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import com.fabula.api.workspace.WorkspaceRole;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.test.web.servlet.MockMvc;

/** Builds users, workspaces and sessions for tests. */
@Component
public class TestData {
    public static final String PASSWORD = "Password123";

    private final UserRepository users;
    private final WorkspaceMembershipRepository memberships;
    private final AuthService auth;
    private final PasswordEncoder encoder;
    private String passwordHash;

    public TestData(UserRepository users, WorkspaceMembershipRepository memberships, AuthService auth, PasswordEncoder encoder) {
        this.users = users;
        this.memberships = memberships;
        this.auth = auth;
        this.encoder = encoder;
    }

    /** A signed-in user: their session and an API client using it. */
    public record Actor(SessionResponse session, Api api) {
        public UUID userId() { return session.user().id(); }
        public UUID workspaceId() { return session.workspace().id(); }
        public String token() { return session.token(); }
        /** "/api/v1/workspaces/{workspaceId}" + rest */
        public String ws(String rest) { return "/api/v1/workspaces/" + workspaceId() + rest; }
    }

    public static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@acme.test";
    }

    /** Registers a workspace through the API; returns its administrator. */
    public Actor registerWorkspace(MockMvc mvc, String name, String email, String displayName) {
        Api.Res r = new Api(mvc, null).post("/api/v1/auth/register-workspace", Map.of(
                "workspaceName", name, "email", email, "displayName", displayName, "password", PASSWORD));
        if (r.status() != 201) throw new IllegalStateException("registerWorkspace failed: " + r.body());
        String token = r.str("$.token");
        return new Actor(auth.sessionResponse(token), new Api(mvc, token));
    }

    public Actor registerWorkspace(MockMvc mvc) {
        return registerWorkspace(mvc, "Acme", uniqueEmail("admin"), "Ada Admin");
    }

    /** Creates (or reuses) a user directly in the database as an active member and signs them in. */
    public Actor addMember(MockMvc mvc, UUID workspaceId, String email, String displayName, WorkspaceRole role, ClientType client) {
        String e = email != null ? email : uniqueEmail("user");
        User u = users.findByEmail(e).orElseGet(() -> {
            User n = new User();
            n.setEmail(e);
            n.setDisplayName(displayName != null ? displayName : e.substring(0, e.indexOf('@')));
            if (passwordHash == null) passwordHash = encoder.encode(PASSWORD);
            n.setPasswordHash(passwordHash);
            return users.save(n);
        });
        WorkspaceMembership m = new WorkspaceMembership();
        m.setWorkspaceId(workspaceId);
        m.setUserId(u.getId());
        m.setRole(role != null ? role : WorkspaceRole.MEMBER);
        memberships.save(m);
        String token = auth.createSession(u.getId(), workspaceId, client != null ? client : ClientType.WEB);
        return new Actor(auth.sessionResponse(token), new Api(mvc, token));
    }

    /** A second session (another device) for an existing actor. */
    public Actor addMemberSession(MockMvc mvc, Actor actor, ClientType client) {
        String token = auth.createSession(actor.userId(), actor.workspaceId(), client);
        return new Actor(auth.sessionResponse(token), new Api(mvc, token));
    }

    public Actor addMember(MockMvc mvc, UUID workspaceId, String displayName) {
        return addMember(mvc, workspaceId, null, displayName, null, null);
    }

    public Actor addMember(MockMvc mvc, UUID workspaceId) {
        return addMember(mvc, workspaceId, null, null, null, null);
    }
}
