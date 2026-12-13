package com.fabula.api.invitation;

import static com.fabula.api.support.TestData.PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.audit.AuditAction;
import com.fabula.api.audit.AuditEventRepository;
import com.fabula.api.auth.ClientType;
import com.fabula.api.mail.Mailer;
import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.TestData.Actor;
import com.fabula.api.workspace.WorkspaceMembershipRepository;
import com.fabula.api.workspace.WorkspaceRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class InvitationTest extends IntegrationTest {
    @Autowired Mailer mailer;
    @Autowired InvitationRepository invitations;
    @Autowired AuditEventRepository audit;
    @Autowired WorkspaceMembershipRepository memberships;
    Actor admin;

    @BeforeEach
    void setUp() {
        mailer.outbox.clear();
        admin = data.registerWorkspace(mvc, "Acme", TestDataEmails.admin(), "Ada");
    }

    static class TestDataEmails {
        static String admin() { return com.fabula.api.support.TestData.uniqueEmail("admin"); }
    }

    Api.Res invite(Actor who, String email) {
        return who.api().post(admin.ws("/admin/invitations"), Map.of("email", email));
    }

    String token(String email) {
        return invite(admin, email).str("$.token");
    }

    @Test
    void createsASingleUse7DayLinkEmailsItAndAuditsIt() { // FR-ADM-01, FR-ADM-11
        Api.Res r = invite(admin, "New@Acme.test");
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.str("$.email")).isEqualTo("new@acme.test");
        assertThat(r.str("$.status")).isEqualTo("PENDING");
        assertThat(r.<Boolean>json("$.emailSent")).isTrue();
        assertThat(Base64.getUrlDecoder().decode(r.str("$.token")).length).isGreaterThanOrEqualTo(16);
        assertThat(r.str("$.inviteUrl")).endsWith("/invite/" + r.str("$.token"));
        Duration ttl = Duration.between(Instant.now(), Instant.parse(r.str("$.expiresAt")));
        assertThat(ttl).isBetween(Duration.ofDays(7).minusMinutes(1), Duration.ofDays(7));

        assertThat(mailer.outbox).hasSize(1);
        assertThat(mailer.outbox.get(0).to()).isEqualTo("new@acme.test");
        assertThat(mailer.outbox.get(0).text()).contains(r.str("$.inviteUrl"));

        assertThat(audit.findAll()).extracting(e -> e.getAction()).containsExactly(AuditAction.INVITATION_CREATED);
        assertThat(invitations.findAll().get(0).getTokenHash()).isNotEqualTo(r.str("$.token"));
    }

    @Test
    void rejectsExistingMembersAndPendingInvitations() {
        data.addMember(mvc, admin.workspaceId(), "m@acme.test", null, null, null);
        assertThat(invite(admin, "m@acme.test").code()).isEqualTo("ALREADY_MEMBER");
        assertThat(invite(admin, admin.session().user().email()).code()).isEqualTo("ALREADY_MEMBER");
        invite(admin, "p@acme.test");
        Api.Res dup = invite(admin, "p@acme.test");
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.code()).isEqualTo("INVITATION_PENDING");
        invitations.findAll().forEach(i -> { i.setExpiresAt(Instant.now().minusSeconds(1)); invitations.save(i); });
        assertThat(invite(admin, "p@acme.test").status()).isEqualTo(201); // expired ones do not block
    }

    @Test
    void onlyAdministratorsOnTheWebClientInTheirOwnWorkspaceCanInvite() {
        Actor member = data.addMember(mvc, admin.workspaceId());
        assertThat(invite(member, "x@acme.test").status()).isEqualTo(403);
        Actor mobileAdmin = data.addMember(mvc, admin.workspaceId(), null, null, WorkspaceRole.ADMINISTRATOR, ClientType.ANDROID);
        assertThat(invite(mobileAdmin, "x@acme.test").code()).isEqualTo("WEB_CLIENT_ONLY");
        Actor other = data.registerWorkspace(mvc);
        Api.Res r = other.api().post(admin.ws("/admin/invitations"), Map.of("email", "x@acme.test"));
        assertThat(r.code()).isEqualTo("WORKSPACE_MISMATCH");
    }

    @Test
    void aNewPersonRegistersAndBecomesAMember() { // FR-AUTH-01
        String t = token("newbie@acme.test");
        Api.Res info = anon().get("/api/v1/invitations/" + t);
        assertThat(info.str("$.email")).isEqualTo("newbie@acme.test");
        assertThat(info.<Boolean>json("$.accountExists")).isFalse();
        assertThat(info.str("$.workspace.name")).isEqualTo("Acme");

        Api.Res r = anon().post("/api/v1/invitations/" + t + "/accept", Map.of("displayName", "Newbie", "password", PASSWORD));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.str("$.user.email")).isEqualTo("newbie@acme.test");
        assertThat(r.str("$.workspace.id")).isEqualTo(admin.workspaceId().toString());
        assertThat(r.str("$.workspace.role")).isEqualTo("MEMBER");

        Api.Res again = anon().post("/api/v1/invitations/" + t + "/accept", Map.of("displayName", "X", "password", PASSWORD));
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.code()).isEqualTo("INVITATION_USED");
        assertThat(anon().get("/api/v1/invitations/" + t).code()).isEqualTo("INVITATION_USED");
    }

    @Test
    void validatesTheRegistrationFields() {
        String t = token("v@acme.test");
        Api.Res r = anon().post("/api/v1/invitations/" + t + "/accept", Map.of("password", "weak"));
        assertThat(r.status()).isEqualTo(422);
        assertThat(r.<String>list("$.fieldErrors[*].field")).containsExactlyInAnyOrder("displayName", "password");
        assertThat(invitations.findAll().get(0).getUsedAt()).isNull();
    }

    @Test
    void anExistingAccountAuthenticatesInsteadOfRegistering() {
        Actor other = data.registerWorkspace(mvc, "Other", "exists@acme.test", "E");
        String t = token("exists@acme.test");
        assertThat(anon().get("/api/v1/invitations/" + t).<Boolean>json("$.accountExists")).isTrue();
        assertThat(anon().post("/api/v1/invitations/" + t + "/accept", Map.of("password", "Wrong12345")).status()).isEqualTo(401);
        Api.Res ok = anon().post("/api/v1/invitations/" + t + "/accept", Map.of("password", PASSWORD));
        assertThat(ok.status()).isEqualTo(200);
        assertThat(ok.str("$.workspace.id")).isEqualTo(admin.workspaceId().toString());
        assertThat(ok.str("$.user.id")).isEqualTo(other.userId().toString());
    }

    @Test
    void rejectsInvalidAndExpiredLinks() {
        assertThat(anon().get("/api/v1/invitations/not-a-real-token-at-all").status()).isEqualTo(404);
        String t = token("late@acme.test");
        invitations.findAll().forEach(i -> { i.setExpiresAt(Instant.now().minusSeconds(1)); invitations.save(i); });
        assertThat(anon().post("/api/v1/invitations/" + t + "/accept", Map.of("displayName", "L", "password", PASSWORD)).code())
                .isEqualTo("INVITATION_EXPIRED");
    }
}
