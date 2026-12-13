package com.fabula.api.auth;

import static com.fabula.api.support.TestData.PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.RealtimeCapture;
import com.fabula.api.support.TestData.Actor;
import com.fabula.api.user.UserRepository;
import com.fabula.api.workspace.MembershipStatus;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import com.fabula.api.workspace.WorkspaceSettingsRepository;
import com.fabula.api.workspace.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AuthTest extends IntegrationTest {
    @Autowired UserRepository users;
    @Autowired WorkspaceRepository workspaces;
    @Autowired WorkspaceSettingsRepository settings;
    @Autowired WorkspaceMembershipRepository memberships;
    @Autowired SessionRepository sessions;

    Api.Res login(String email, String password) {
        return anon().post("/api/v1/auth/login", Map.of("email", email, "password", password));
    }

    @Nested
    class WorkspaceRegistration { // FR-AUTH-02
        @Test
        void createsWorkspaceAdminAccountAndSessionTogether() {
            Actor a = data.registerWorkspace(mvc, "Acme", "Boss@Acme.test", "Boss");
            assertThat(a.token()).isNotBlank();
            assertThat(a.session().user().email()).isEqualTo("boss@acme.test");
            assertThat(a.session().workspace().name()).isEqualTo("Acme");
            assertThat(a.session().workspace().role().name()).isEqualTo("ADMINISTRATOR");
            assertThat(settings.findById(a.workspaceId()).orElseThrow().getAuditRetentionDays()).isEqualTo(90);
        }

        @Test
        void rejectsAUsedEmailAndCreatesNothing() {
            data.registerWorkspace(mvc, "Acme", "a@acme.test", "A");
            Api.Res r = anon().post("/api/v1/auth/register-workspace", Map.of(
                    "workspaceName", "Other", "email", "A@acme.test", "displayName", "X", "password", PASSWORD));
            assertThat(r.status()).isEqualTo(409);
            assertThat(r.code()).isEqualTo("EMAIL_ALREADY_REGISTERED");
            assertThat(workspaces.count()).isEqualTo(1);
        }

        @Test
        void enforcesPasswordRules() { // BR-18
            for (String pw : List.of("short1", "onlyletterslong", "1234567890123")) {
                Api.Res r = anon().post("/api/v1/auth/register-workspace", Map.of(
                        "workspaceName", "W", "email", "p@acme.test", "displayName", "P", "password", pw));
                assertThat(r.status()).isEqualTo(422);
                assertThat(r.str("$.fieldErrors[0].field")).isEqualTo("password");
            }
        }

        @Test
        void storesOnlyASaltedArgon2Hash() {
            data.registerWorkspace(mvc, "Acme", "h@acme.test", "H");
            String hash = users.findByEmail("h@acme.test").orElseThrow().getPasswordHash();
            assertThat(hash).doesNotContain(PASSWORD).startsWith("$argon2id$");
        }
    }

    @Nested
    class Login { // FR-AUTH-03, BR-21
        @Test
        void logsStraightInWithOneWorkspace() {
            data.registerWorkspace(mvc, "Acme", "one@acme.test", "One");
            Api.Res r = login("one@acme.test", PASSWORD);
            assertThat(r.status()).isEqualTo(200);
            assertThat(r.str("$.status")).isEqualTo("AUTHENTICATED");
            assertThat(r.str("$.session.token")).isNotBlank();
        }

        @Test
        void sameErrorForUnknownEmailAndWrongPassword() {
            data.registerWorkspace(mvc, "Acme", "x@acme.test", "X");
            Api.Res a = login("nobody@acme.test", PASSWORD);
            Api.Res b = login("x@acme.test", "Wrong12345");
            assertThat(a.status()).isEqualTo(401);
            assertThat(b.status()).isEqualTo(401);
            assertThat(a.body()).isEqualTo(b.body());
            assertThat(a.str("$.message")).isEqualTo("Invalid email or password");
        }

        @Test
        void blocksFor10MinutesAfter5FailedAttempts() {
            data.registerWorkspace(mvc, "Acme", "lock@acme.test", "L");
            for (int i = 0; i < 4; i++) assertThat(login("lock@acme.test", "Wrong12345").status()).isEqualTo(401);
            assertThat(login("lock@acme.test", "Wrong12345").status()).isEqualTo(423);
            Api.Res good = login("lock@acme.test", PASSWORD);
            assertThat(good.status()).isEqualTo(423);
            assertThat(good.code()).isEqualTo("LOGIN_BLOCKED");
            var u = users.findByEmail("lock@acme.test").orElseThrow();
            assertThat(Duration.between(Instant.now(), u.getLockedUntil()).toMinutes()).isBetween(9L, 10L);
            u.setLockedUntil(Instant.now().minusSeconds(1));
            users.save(u);
            assertThat(login("lock@acme.test", PASSWORD).status()).isEqualTo(200);
        }

        @Test
        void successfulLoginResetsTheFailureCounter() {
            data.registerWorkspace(mvc, "Acme", "reset@acme.test", "R");
            for (int i = 0; i < 4; i++) login("reset@acme.test", "Wrong12345");
            assertThat(login("reset@acme.test", PASSWORD).status()).isEqualTo(200);
            for (int i = 0; i < 4; i++) assertThat(login("reset@acme.test", "Wrong12345").status()).isEqualTo(401);
        }

        @Test
        void asksToChooseAWorkspaceWhenTheUserHasSeveral() {
            Actor beta = data.registerWorkspace(mvc, "Beta", "multi@acme.test", "Multi");
            Actor alpha = data.registerWorkspace(mvc);
            alpha = new Actor(alpha.session(), alpha.api());
            data.addMember(mvc, alpha.workspaceId(), "multi@acme.test", null, null, null);

            Api.Res r = login("multi@acme.test", PASSWORD);
            assertThat(r.str("$.status")).isEqualTo("WORKSPACE_SELECTION_REQUIRED");
            assertThat(r.<String>list("$.workspaces[*].name")).containsExactly("Acme", "Beta");

            Api.Res sel = anon().post("/api/v1/auth/select-workspace",
                    Map.of("loginTicket", r.str("$.loginTicket"), "workspaceId", beta.workspaceId().toString()));
            assertThat(sel.status()).isEqualTo(200);
            assertThat(sel.str("$.workspace.id")).isEqualTo(beta.workspaceId().toString());

            Api.Res forged = anon().post("/api/v1/auth/select-workspace",
                    Map.of("loginTicket", r.str("$.loginTicket") + "x", "workspaceId", beta.workspaceId().toString()));
            assertThat(forged.status()).isEqualTo(401);

            Api.Res direct = anon().post("/api/v1/auth/login", Map.of("email", "multi@acme.test", "password", PASSWORD,
                    "workspaceId", alpha.workspaceId().toString()));
            assertThat(direct.str("$.status")).isEqualTo("AUTHENTICATED");
            assertThat(direct.str("$.session.workspace.name")).isEqualTo("Acme");
        }

        @Test
        void refusesLoginForADeactivatedMembership() {
            Actor admin = data.registerWorkspace(mvc);
            Actor m = data.addMember(mvc, admin.workspaceId(), "gone@acme.test", null, null, null);
            var wm = memberships.findByWorkspaceIdAndUserId(admin.workspaceId(), m.userId()).orElseThrow();
            wm.setStatus(MembershipStatus.DEACTIVATED);
            memberships.save(wm);
            Api.Res r = login("gone@acme.test", PASSWORD);
            assertThat(r.status()).isEqualTo(403);
            assertThat(r.code()).isEqualTo("NO_ACTIVE_WORKSPACE");
        }
    }

    @Nested
    class Sessions { // FR-AUTH-04
        @Test
        void requiresAValidBearerToken() {
            assertThat(anon().get("/api/v1/auth/session").status()).isEqualTo(401);
            Api.Res r = new Api(mvc, "garbage").get("/api/v1/auth/session");
            assertThat(r.status()).isEqualTo(401);
            assertThat(r.code()).isEqualTo("SESSION_INVALID");
        }

        @Test
        void returnsTheCurrentSession() {
            Actor a = data.registerWorkspace(mvc, "Acme", "me@acme.test", "Me");
            Api.Res r = a.api().get("/api/v1/auth/session");
            assertThat(r.status()).isEqualTo(200);
            assertThat(r.str("$.user.email")).isEqualTo("me@acme.test");
            assertThat(r.str("$.workspace.role")).isEqualTo("ADMINISTRATOR");
        }

        @Test
        void logoutEndsOnlyThisSessionAndClosesItsRealtimeConnection() {
            Actor a = data.registerWorkspace(mvc, "Acme", "dev@acme.test", "Dev");
            String other = login("dev@acme.test", PASSWORD).str("$.session.token");
            String sessionId = a.api().get("/api/v1/auth/session").str("$.sessionId");
            try (RealtimeCapture cap = new RealtimeCapture(realtime)) {
                assertThat(a.api().post("/api/v1/auth/logout").status()).isEqualTo(204);
                assertThat(cap.revokedSessions).containsExactly(UUID.fromString(sessionId));
            }
            assertThat(a.api().get("/api/v1/auth/session").status()).isEqualTo(401);
            assertThat(new Api(mvc, other).get("/api/v1/auth/session").status()).isEqualTo(200);
        }

        @Test
        void rejectsExpiredSessionsAndExtendsActiveOnes() {
            Actor a = data.registerWorkspace(mvc);
            UUID id = UUID.fromString(a.api().get("/api/v1/auth/session").str("$.sessionId"));
            Session s = sessions.findById(id).orElseThrow();
            s.setLastActivityAt(Instant.now().minus(Duration.ofMinutes(2)));
            s.setExpiresAt(Instant.now().plusSeconds(60));
            sessions.save(s);
            a.api().get("/api/v1/auth/session");
            assertThat(sessions.findById(id).orElseThrow().getExpiresAt())
                    .isAfter(Instant.now().plus(Duration.ofMinutes(719)));
            s = sessions.findById(id).orElseThrow();
            s.setExpiresAt(Instant.now().minusSeconds(1));
            sessions.save(s);
            Api.Res r = a.api().get("/api/v1/auth/session");
            assertThat(r.status()).isEqualTo(401);
            assertThat(r.code()).isEqualTo("SESSION_INVALID");
        }

        @Test
        void storesOnlyTheSha256OfTheToken() {
            Actor a = data.registerWorkspace(mvc);
            Session s = sessions.findAll().get(0);
            assertThat(s.getTokenHash()).isNotEqualTo(a.token()).matches("[0-9a-f]{64}");
        }

        @Test
        void rejectsAWorkspaceInThePathThatDiffersFromTheSession() {
            Actor a = data.registerWorkspace(mvc);
            Actor b = data.registerWorkspace(mvc);
            Api.Res r = b.api().get(a.ws("/channels"));
            assertThat(r.status()).isEqualTo(403);
            assertThat(r.code()).isEqualTo("WORKSPACE_MISMATCH");
        }
    }
}
