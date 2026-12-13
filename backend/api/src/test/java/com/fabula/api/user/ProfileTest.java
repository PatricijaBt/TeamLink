package com.fabula.api.user;

import static com.fabula.api.support.TestData.PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.TestData.Actor;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** FR-AUTH-05 */
class ProfileTest extends IntegrationTest {

    @Test
    void readsAndEditsTheDisplayName() {
        Actor a = data.registerWorkspace(mvc, "Acme", "p@acme.test", "Old");
        assertThat(a.api().get("/api/v1/me").str("$.displayName")).isEqualTo("Old");
        Api.Res r = a.api().patch("/api/v1/me", Map.of("displayName", "  New Name "));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.str("$.displayName")).isEqualTo("New Name");
    }

    @Test
    void theEmailCannotBeChanged() {
        Actor a = data.registerWorkspace(mvc, "Acme", "fixed@acme.test", "F");
        a.api().patch("/api/v1/me", Map.of("displayName", "X", "email", "new@acme.test"));
        assertThat(a.api().get("/api/v1/me").str("$.email")).isEqualTo("fixed@acme.test");
    }

    @Test
    void changesThePasswordWithTheCurrentOneAndEndsOtherSessions() {
        Actor a = data.registerWorkspace(mvc, "Acme", "pw@acme.test", "P");
        String other = anon().post("/api/v1/auth/login", Map.of("email", "pw@acme.test", "password", PASSWORD))
                .str("$.session.token");

        Api.Res wrong = a.api().post("/api/v1/me/password", Map.of("currentPassword", "nope", "newPassword", "NewPassword9"));
        assertThat(wrong.status()).isEqualTo(422);
        assertThat(wrong.str("$.fieldErrors[0].field")).isEqualTo("currentPassword");
        assertThat(a.api().post("/api/v1/me/password", Map.of("currentPassword", PASSWORD, "newPassword", "weak")).status())
                .isEqualTo(422);

        assertThat(a.api().post("/api/v1/me/password", Map.of("currentPassword", PASSWORD, "newPassword", "NewPassword9"))
                .status()).isEqualTo(204);
        assertThat(a.api().get("/api/v1/me").status()).isEqualTo(200);
        assertThat(new Api(mvc, other).get("/api/v1/me").status()).isEqualTo(401);
        assertThat(anon().post("/api/v1/auth/login", Map.of("email", "pw@acme.test", "password", "NewPassword9")).status())
                .isEqualTo(200);
    }
}
