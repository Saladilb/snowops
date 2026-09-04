package com.snowops.service;

import com.snowops.common.DomainException;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DriverLifecycleTimestampTest {
    @Mock SnowOpsRepository repository;
    @Mock TrackingRepository trackingRepository;
    @Mock OperationsRepository operationsRepository;
    @Mock ApiMapper mapper;
    @Mock DriverLinkService driverLinkService;
    @Mock DriverWebSessionService driverWebSessionService;
    @Mock CoverageFinalizationService coverageFinalizationService;
    @Mock OperationLifecycleService operationLifecycleService;
    @Mock AuditService auditService;
    @Mock WorkSessionQueryService queryService;
    @Mock NotificationService notifications;

    private WorkSessionService service;

    @BeforeEach
    void setUp() {
        service = new WorkSessionService(repository, trackingRepository, operationsRepository, mapper,
            driverLinkService, driverWebSessionService, coverageFinalizationService, operationLifecycleService,
            auditService, new WorkSessionStateMachine(), queryService, notifications, false);
    }

    @Test
    void acceptsOfflineCommandTimeInsideActiveSession() {
        WorkSession session = sessionStarted(Instant.now().minusSeconds(600));
        Instant occurredAt = Instant.now().minusSeconds(120);

        assertThat(service.resolveDriverOccurredAt(session, occurredAt, "INVALID")).isEqualTo(occurredAt);
    }

    @Test
    void rejectsCommandBeforeSessionStart() {
        WorkSession session = sessionStarted(Instant.now().minusSeconds(60));

        assertThatThrownBy(() -> service.resolveDriverOccurredAt(session, Instant.now().minusSeconds(300), "INVALID"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("INVALID");
    }

    @Test
    void rejectsStaleOfflineCommand() {
        WorkSession session = sessionStarted(Instant.now().minusSeconds(60 * 60 * 60));

        assertThatThrownBy(() -> service.resolveDriverOccurredAt(session, Instant.now().minusSeconds(49 * 60 * 60), "INVALID"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("INVALID");
    }

    @Test
    void clampsSmallClockSkewToServerTime() {
        WorkSession session = sessionStarted(Instant.now().minusSeconds(60));
        Instant resolved = service.resolveDriverOccurredAt(session, Instant.now().plusSeconds(30), "INVALID");
        assertThat(resolved).isBeforeOrEqualTo(Instant.now());
    }

    @Test
    void rejectsCommandBeforeLatestResume() {
        WorkSession session = sessionStarted(Instant.now().minusSeconds(600));
        Instant resumedAt = Instant.now().minusSeconds(60);
        when(trackingRepository.latestClosedPauseEnd(session.getId())).thenReturn(Optional.of(resumedAt));

        assertThatThrownBy(() -> service.resolveDriverOccurredAt(session, resumedAt.minusSeconds(30), "INVALID"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("INVALID");
    }

    private WorkSession sessionStarted(Instant startedAt) {
        WorkSession session = new WorkSession();
        session.setId(UUID.randomUUID());
        session.setStartedAt(startedAt);
        return session;
    }
}
