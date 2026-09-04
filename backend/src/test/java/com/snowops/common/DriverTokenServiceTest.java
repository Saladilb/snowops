package com.snowops.common;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DriverTokenServiceTest {
    private final DriverTokenService service = new DriverTokenService("test-secret-with-32-characters!!");

    @Test
    void issuesDeterministicSignedVersionedToken() {
        UUID id = UUID.fromString("50000000-0000-0000-0000-000000000001");
        Instant expiresAt = Instant.parse("2100-01-01T00:00:00Z");
        String token = service.issue(id, 3, expiresAt);

        DriverTokenService.ParsedDriverToken parsed = service.verify(token);
        assertThat(parsed.sessionId()).isEqualTo(id);
        assertThat(parsed.version()).isEqualTo(3);
        assertThat(parsed.expiresAt()).isEqualTo(expiresAt);
        assertThat(service.issue(id, 3, expiresAt)).isEqualTo(token);
    }

    @Test
    void rejectsExpiredToken() {
        UUID id = UUID.randomUUID();
        String token = service.issue(id, 1, Instant.parse("2020-01-01T00:00:00Z"));

        assertThatThrownBy(() -> service.verify(token)).isInstanceOf(DomainException.class);
    }

    @Test
    void rejectsTamperedToken() {
        UUID id = UUID.randomUUID();
        String token = service.issue(id, 1, Instant.parse("2100-01-01T00:00:00Z"));

        assertThatThrownBy(() -> service.verify(token + "x")).isInstanceOf(DomainException.class);
    }
}
