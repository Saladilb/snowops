package com.snowops.service;

import com.snowops.common.DomainException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

@Component
public class RecoveryPayloadCipher {
    private static final byte[] MAGIC = new byte[]{'S', 'N', 'R', '1'};
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public RecoveryPayloadCipher(
        @Value("${snowops.sensitive-data.encryption-secret:${snowops.idempotency.encryption-secret}}") String secret) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("Recovery encryption secret must contain at least 32 characters");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update("snowops-recovery-object-v1\u0000".getBytes(StandardCharsets.UTF_8));
            digest.update(secret.getBytes(StandardCharsets.UTF_8));
            this.key = new SecretKeySpec(digest.digest(), "AES");
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Could not initialize recovery payload encryption", exception);
        }
    }

    public InputStream encrypting(InputStream plaintext) {
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        byte[] header = new byte[MAGIC.length + IV_BYTES];
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
        System.arraycopy(iv, 0, header, MAGIC.length, IV_BYTES);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new SequenceInputStream(new ByteArrayInputStream(header), new CipherInputStream(plaintext, cipher));
        } catch (GeneralSecurityException exception) {
            throw DomainException.internal("RECOVERY_ENCRYPTION_FAILED",
                "Не удалось зашифровать recovery-пакет.", exception);
        }
    }

    public InputStream decrypting(InputStream ciphertext) {
        byte[] header;
        try {
            header = ciphertext.readNBytes(MAGIC.length + IV_BYTES);
        } catch (IOException exception) {
            throw DomainException.internal("RECOVERY_DECRYPTION_FAILED",
                "Не удалось прочитать зашифрованный recovery-пакет.", exception);
        }
        if (header.length != MAGIC.length + IV_BYTES
            || !MessageDigest.isEqual(MAGIC, Arrays.copyOfRange(header, 0, MAGIC.length))) {
            throw DomainException.internal("RECOVERY_STORAGE_FORMAT_INVALID",
                "Recovery-пакет в хранилище имеет неизвестный формат.");
        }
        byte[] iv = Arrays.copyOfRange(header, MAGIC.length, header.length);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new CipherInputStream(ciphertext, cipher);
        } catch (GeneralSecurityException exception) {
            throw DomainException.internal("RECOVERY_DECRYPTION_FAILED",
                "Не удалось расшифровать recovery-пакет.", exception);
        }
    }
}
