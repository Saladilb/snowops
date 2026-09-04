package com.snowops.service;

import com.snowops.common.DomainException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyCipherTest {
    private final IdempotencyCipher cipher = new IdempotencyCipher(
        "unit-test-idempotency-encryption-secret-0000000000000000000000000000");

    @Test
    void encryptsWithoutPersistingPlaintextAndRoundTrips() {
        byte[] plaintext = "driver#token=secret-bootstrap-token".getBytes(StandardCharsets.UTF_8);

        String encrypted = cipher.encrypt(plaintext);

        assertThat(encrypted).startsWith("v1.").doesNotContain("secret-bootstrap-token");
        assertThat(cipher.decrypt(encrypted)).isEqualTo(plaintext);
    }

    @Test
    void rejectsTamperedReceipt() {
        String encrypted = cipher.encrypt("safe-result".getBytes(StandardCharsets.UTF_8));
        byte[] envelope = Base64.getUrlDecoder().decode(encrypted.substring("v1.".length()));
        envelope[envelope.length - 1] ^= 0x01;
        String tampered = "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(envelope);

        assertThatThrownBy(() -> cipher.decrypt(tampered))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("IDEMPOTENCY_RECEIPT_TAMPERED");
    }
}
