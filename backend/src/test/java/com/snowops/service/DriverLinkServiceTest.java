package com.snowops.service;

import com.snowops.common.DriverTokenService;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DriverLinkServiceTest {
    @Mock SnowOpsRepository repository;
    @Mock DriverTokenService tokenService;

    @Test
    void exchangeValidationUsesLockedWorkSessionAndSeesRevocation() {
        UUID sessionId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plusSeconds(3600);
        var parsed = new DriverTokenService.ParsedDriverToken(sessionId, 3, expiresAt);
        WorkSession session = new WorkSession();
        session.setId(sessionId);
        session.setDriverTokenVersion(3);
        session.setDriverTokenExpiresAt(expiresAt);
        session.setDriverTokenRevokedAt(Instant.now());
        when(tokenService.verify("bootstrap-token")).thenReturn(parsed);
        when(repository.requireWorkSessionForUpdate(sessionId)).thenReturn(session);
        DriverLinkService service = new DriverLinkService(repository, tokenService, 24);

        assertThatThrownBy(() -> service.resolveForUpdate("bootstrap-token"))
            .isInstanceOf(DomainException.class)
            .hasMessageContaining("отозвана");
        verify(repository).requireWorkSessionForUpdate(sessionId);
    }

    @Test
    void lockedExchangeValidationReturnsCurrentSession() {
        UUID sessionId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plusSeconds(3600);
        var parsed = new DriverTokenService.ParsedDriverToken(sessionId, 3, expiresAt);
        WorkSession session = new WorkSession();
        session.setId(sessionId);
        session.setDriverTokenVersion(3);
        session.setDriverTokenExpiresAt(expiresAt);
        when(tokenService.verify("bootstrap-token")).thenReturn(parsed);
        when(repository.requireWorkSessionForUpdate(sessionId)).thenReturn(session);
        DriverLinkService service = new DriverLinkService(repository, tokenService, 24);

        assertThat(service.resolveForUpdate("bootstrap-token")).isSameAs(session);
    }
}
