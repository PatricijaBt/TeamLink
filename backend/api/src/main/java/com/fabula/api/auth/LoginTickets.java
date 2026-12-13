package com.fabula.api.auth;

import com.fabula.api.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Short-lived self-contained login ticket (system description 4.2): issued after the password check
 * to users with several workspaces and exchanged for a session once a workspace is selected.
 * Format: base64url("userId|clientType|expiryEpochSeconds") + "." + base64url(HMAC-SHA256).
 */
@Component
public class LoginTickets {
    public static final long TTL_SECONDS = 300;
    private final byte[] secret;

    public LoginTickets(AppProperties props) {
        this.secret = props.appSecret().getBytes(StandardCharsets.UTF_8);
    }

    public record Ticket(UUID userId, ClientType clientType) {}

    public String issue(UUID userId, ClientType clientType) {
        String body = userId + "|" + clientType + "|" + (Instant.now().getEpochSecond() + TTL_SECONDS);
        String b = b64(body.getBytes(StandardCharsets.UTF_8));
        return b + "." + b64(hmac(b));
    }

    public Optional<Ticket> verify(String ticket) {
        try {
            int dot = ticket.indexOf('.');
            if (dot < 0) return Optional.empty();
            String b = ticket.substring(0, dot);
            byte[] sig = Base64.getUrlDecoder().decode(ticket.substring(dot + 1));
            if (!MessageDigest.isEqual(sig, hmac(b))) return Optional.empty();
            String[] parts = new String(Base64.getUrlDecoder().decode(b), StandardCharsets.UTF_8).split("\\|");
            if (Long.parseLong(parts[2]) < Instant.now().getEpochSecond()) return Optional.empty();
            return Optional.of(new Ticket(UUID.fromString(parts[0]), ClientType.valueOf(parts[1])));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private byte[] hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String b64(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
