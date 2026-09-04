package com.snowops.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Produces a non-reversible, short identifier for rate-limit and diagnostic keys. */
public final class SecretBucket {
    private SecretBucket() {
    }

    public static String fingerprint(String secret) {
        if (secret == null || secret.isBlank()) return "missing";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
