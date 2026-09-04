package com.snowops.service;

import com.snowops.common.DomainException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

@Component
public class SensitiveDataCipher {
    private static final String PREFIX = "v1.";
    private static final int IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom secureRandom = new SecureRandom();

    public SensitiveDataCipher(@Value("${snowops.sensitive-data.encryption-secret:${snowops.idempotency.encryption-secret}}") String secret) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("Sensitive-data encryption secret must contain at least 32 characters");
        }
        try {
            this.key = new SecretKeySpec(MessageDigest.getInstance("SHA-256")
                .digest(secret.getBytes(StandardCharsets.UTF_8)), "AES");
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Could not initialize sensitive-data encryption", exception);
        }
    }

    public String encryptString(String plaintext) {
        return encrypt(plaintext == null ? new byte[0] : plaintext.getBytes(StandardCharsets.UTF_8));
    }

    public String decryptString(String ciphertext) {
        return new String(decrypt(ciphertext), StandardCharsets.UTF_8);
    }

    public String encrypt(byte[] plaintext) {
        byte[] iv = new byte[IV_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext);
            byte[] envelope = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, envelope, 0, iv.length);
            System.arraycopy(encrypted, 0, envelope, iv.length, encrypted.length);
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(envelope);
        } catch (GeneralSecurityException exception) {
            throw DomainException.internal("SENSITIVE_DATA_ENCRYPTION_FAILED", "Не удалось зашифровать чувствительные данные.", exception);
        }
    }

    public byte[] decrypt(String ciphertext) {
        if (ciphertext == null || !ciphertext.startsWith(PREFIX)) {
            throw DomainException.internal("SENSITIVE_DATA_FORMAT_INVALID", "Зашифрованные данные имеют неизвестный формат.");
        }
        byte[] envelope;
        try {
            envelope = Base64.getUrlDecoder().decode(ciphertext.substring(PREFIX.length()));
        } catch (IllegalArgumentException exception) {
            throw DomainException.internal("SENSITIVE_DATA_FORMAT_INVALID", "Зашифрованные данные повреждены.", exception);
        }
        if (envelope.length <= IV_BYTES + 16) {
            throw DomainException.internal("SENSITIVE_DATA_FORMAT_INVALID", "Зашифрованные данные повреждены.");
        }
        byte[] iv = Arrays.copyOfRange(envelope, 0, IV_BYTES);
        byte[] encrypted = Arrays.copyOfRange(envelope, IV_BYTES, envelope.length);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return cipher.doFinal(encrypted);
        } catch (AEADBadTagException exception) {
            throw DomainException.internal("SENSITIVE_DATA_TAMPERED", "Зашифрованные данные не прошли проверку целостности.", exception);
        } catch (GeneralSecurityException exception) {
            throw DomainException.internal("SENSITIVE_DATA_DECRYPTION_FAILED", "Не удалось расшифровать чувствительные данные.", exception);
        }
    }
}
