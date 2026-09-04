package com.snowops.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

@Service
public class DriverTokenService {
    private final byte[] secret;

    public DriverTokenService(@Value("${snowops.driver-token-secret}") String secret) {
        if (secret == null || secret.length() < 16) {
            throw new IllegalArgumentException("SNOWOPS_DRIVER_TOKEN_SECRET должен содержать не менее 16 символов");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String issue(UUID sessionId, int tokenVersion, Instant expiresAt) {
        if (expiresAt == null) {
            throw new IllegalArgumentException("Для водительской ссылки обязателен срок действия");
        }
        String rawPayload = sessionId + ":" + tokenVersion + ":" + expiresAt.getEpochSecond();
        String payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(rawPayload.getBytes(StandardCharsets.UTF_8));
        return payload + "." + sign(payload);
    }

    /** Backward-compatible helper for tests and legacy callers. Creates an already versioned token expiring in seven days. */
    public String issue(UUID sessionId) {
        return issue(sessionId, 1, Instant.now().plusSeconds(7 * 24 * 60 * 60));
    }

    public ParsedDriverToken verify(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 2 || !MessageDigest.isEqual(
                sign(parts[0]).getBytes(StandardCharsets.UTF_8),
                parts[1].getBytes(StandardCharsets.UTF_8))) {
                throw invalidToken();
            }
            String decoded = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            String[] payload = decoded.split(":");
            if (payload.length != 3) {
                throw invalidToken();
            }
            UUID sessionId = UUID.fromString(payload[0]);
            int version = Integer.parseInt(payload[1]);
            Instant expiresAt = Instant.ofEpochSecond(Long.parseLong(payload[2]));
            if (!expiresAt.isAfter(Instant.now())) {
                throw DomainException.gone("DRIVER_LINK_EXPIRED", "Срок действия водительской ссылки истёк.");
            }
            return new ParsedDriverToken(sessionId, version, expiresAt);
        } catch (DomainException ex) {
            throw ex;
        } catch (IllegalArgumentException ex) {
            throw invalidToken();
        }
    }

    private String sign(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw DomainException.internal("DRIVER_TOKEN_SIGNING_FAILED", "Не удалось подписать водительскую ссылку.", ex);
        }
    }

    private DomainException invalidToken() {
        return DomainException.notFound("DRIVER_LINK_INVALID", "Водительская ссылка недействительна.");
    }

    public record ParsedDriverToken(UUID sessionId, int version, Instant expiresAt) {
    }
}
