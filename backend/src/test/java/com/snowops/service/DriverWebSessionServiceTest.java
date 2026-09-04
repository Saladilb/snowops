package com.snowops.service;

import com.snowops.data.DriverWebSessionRepository;
import com.snowops.model.DriverWebSession;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DriverWebSessionServiceTest {
    @Mock DriverWebSessionRepository sessions;
    @Mock DriverLinkService links;

    @Test
    void exchangePersistsHashedCookieAndRevokesBootstrapCredential() {
        WorkSession workSession = new WorkSession();
        workSession.setId(UUID.randomUUID());
        workSession.setDriverTokenExpiresAt(Instant.now().plusSeconds(3600));
        when(links.resolveForUpdate("one-time-link")).thenReturn(workSession);
        DriverWebSessionService service = new DriverWebSessionService(sessions, links, 24, 7, 60);

        DriverWebSessionService.Exchange exchange = service.exchange("one-time-link", "127.0.0.1", "test-agent");

        ArgumentCaptor<DriverWebSession> saved = ArgumentCaptor.forClass(DriverWebSession.class);
        verify(sessions).save(saved.capture());
        verify(links).revoke(workSession, saved.getValue().getCreatedAt());
        assertThat(exchange.workSessionId()).isEqualTo(workSession.getId());
        assertThat(exchange.token()).isNotBlank();
        assertThat(saved.getValue().getTokenHash()).doesNotContain(exchange.token());
        assertThat(saved.getValue().getExpiresAt()).isEqualTo(workSession.getDriverTokenExpiresAt());
    }

    @Test
    void cleanupDeletesOneBoundedBatchPerRun() {
        when(sessions.deleteExpiredOrRevokedBefore(any(Instant.class), anyInt()))
            .thenReturn(1000);
        DriverWebSessionService service = new DriverWebSessionService(sessions, links, 24, 7, 60);

        service.cleanupExpiredSessions();

        verify(sessions).deleteExpiredOrRevokedBefore(any(Instant.class), anyInt());
    }
    @Test
    void resolveReturnsOnlyWorkSessionIdAndThrottlesLastSeenWrites() {
        WorkSession workSession = new WorkSession();
        workSession.setId(UUID.randomUUID());
        DriverWebSession webSession = new DriverWebSession();
        webSession.setWorkSession(workSession);
        webSession.setLastSeenAt(Instant.now().minusSeconds(120));
        when(sessions.activeByHash(anyString(), any(Instant.class))).thenReturn(Optional.of(webSession));
        DriverWebSessionService service = new DriverWebSessionService(sessions, links, 24, 7, 60);

        assertThat(service.resolveId("cookie-secret")).isEqualTo(workSession.getId());
        verify(sessions).touchIfStale(anyString(), any(Instant.class), any(Instant.class));
    }

    @Test
    void resolveDoesNotRewriteFreshLastSeenTimestamp() {
        WorkSession workSession = new WorkSession();
        workSession.setId(UUID.randomUUID());
        DriverWebSession webSession = new DriverWebSession();
        webSession.setWorkSession(workSession);
        webSession.setLastSeenAt(Instant.now());
        when(sessions.activeByHash(anyString(), any(Instant.class))).thenReturn(Optional.of(webSession));
        DriverWebSessionService service = new DriverWebSessionService(sessions, links, 24, 7, 60);

        assertThat(service.resolveId("cookie-secret")).isEqualTo(workSession.getId());

        org.mockito.Mockito.verify(sessions, org.mockito.Mockito.never())
            .touchIfStale(anyString(), any(Instant.class), any(Instant.class));
    }

}
