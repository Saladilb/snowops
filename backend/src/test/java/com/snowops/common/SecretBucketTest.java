package com.snowops.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecretBucketTest {
    @Test
    void fingerprintsCredentialsWithoutLeakingTheirPrefix() {
        String secret = "very-sensitive-driver-cookie";
        String fingerprint = SecretBucket.fingerprint(secret);

        assertThat(fingerprint).hasSize(16).doesNotContain("very-sensitive");
        assertThat(SecretBucket.fingerprint(secret)).isEqualTo(fingerprint);
        assertThat(SecretBucket.fingerprint(null)).isEqualTo("missing");
    }
}
