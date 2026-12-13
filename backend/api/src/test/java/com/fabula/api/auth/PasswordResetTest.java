package com.fabula.api.auth;

import static com.fabula.api.support.TestData.PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.mail.Mailer;
import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import com.fabula.api.support.TestData.Actor;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** FR-AUTH-06 */
class PasswordResetTest extends IntegrationTest {
    @Autowired Mailer mailer;
    @Autowired PasswordResetTokenRepository tokens;

    @BeforeEach
    void clearOutbox() {
        mailer.outbox.clear();
    }

    String tokenFromMail() {
        Matcher m = Pattern.compile("reset-password/([\\w-]+)").matcher(mailer.outbox.getLast().text());
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    Api.Res request(String email) {
        return anon().post("/api/v1/auth/password-reset/request", Map.of("email", email));
    }

    Api.Res confirm(String token, String pw) {
        return anon().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "newPassword", pw));
    }

    @Test
    void answersTheSameForKnownAndUnknownEmails() {
        data.registerWorkspace(mvc, "Acme", "r@acme.test", "R");
        Api.Res a = request("r@acme.test");
        Api.Res b = request("ghost@acme.test");
        assertThat(a.status()).isEqualTo(202);
        assertThat(b.status()).isEqualTo(202);
        assertThat(a.body()).isEqualTo(b.body());
        assertThat(mailer.outbox).hasSize(1);
    }

    @Test
    void resetsThePasswordOnceAndEndsAllSessions() {
        Actor a = data.registerWorkspace(mvc, "Acme", "r@acme.test", "R");
        request("r@acme.test");
        String token = tokenFromMail();
        assertThat(confirm(token, "BrandNew123").status()).isEqualTo(204);
        assertThat(a.api().get("/api/v1/me").status()).isEqualTo(401);
        assertThat(anon().post("/api/v1/auth/login", Map.of("email", "r@acme.test", "password", PASSWORD)).status()).isEqualTo(401);
        assertThat(anon().post("/api/v1/auth/login", Map.of("email", "r@acme.test", "password", "BrandNew123")).status()).isEqualTo(200);
        assertThat(confirm(token, "Another1234").code()).isEqualTo("RESET_TOKEN_INVALID");
    }

    @Test
    void linksExpireAfter30Minutes() {
        data.registerWorkspace(mvc, "Acme", "r@acme.test", "R");
        request("r@acme.test");
        PasswordResetToken t = tokens.findAll().get(0);
        assertThat(Duration.between(Instant.now(), t.getExpiresAt())).isBetween(Duration.ofMinutes(29), Duration.ofMinutes(30));
        t.setExpiresAt(Instant.now().minusSeconds(1));
        tokens.save(t);
        assertThat(confirm(tokenFromMail(), "BrandNew123").status()).isEqualTo(400);
    }
}
