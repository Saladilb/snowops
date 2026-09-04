package com.snowops.service;

import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.UserAccessRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkSessionQueryServiceCredentialTest {
    @Mock SnowOpsRepository repository;
    @Mock UserAccessRepository accessRepository;
    @Mock TrackingRepository trackingRepository;
    @Mock WorkResultRepository resultRepository;
    @Mock ApiMapper mapper;
    @Mock SensitiveDataCipher sensitiveDataCipher;

    private WorkSessionQueryService service;

    @BeforeEach
    void setUp() {
        service = new WorkSessionQueryService(repository, accessRepository, trackingRepository, resultRepository, mapper, sensitiveDataCipher, 72);
    }

    @Test
    void listNeverRequestsDriverCredential() {
        UUID settlementId = UUID.randomUUID();
        WorkSession session = new WorkSession();
        when(repository.require(Settlement.class, settlementId)).thenReturn(new Settlement());
        when(repository.workSessions(settlementId, 200)).thenReturn(List.of(session));

        service.list(settlementId);

        verify(mapper).workSession(session, false, false);
    }

    @Test
    void detailsPropagateExplicitCredentialDecision() {
        UUID sessionId = UUID.randomUUID();
        WorkSession session = new WorkSession();
        when(repository.require(WorkSession.class, sessionId)).thenReturn(session);

        service.get(sessionId, false);
        service.get(sessionId, true);

        verify(mapper).workSession(session, true, false);
        verify(mapper).workSession(session, true, true);
    }
}
