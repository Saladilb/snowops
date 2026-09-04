package com.snowops.service;

import com.snowops.common.DomainEnums.WorkOperationStatus;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.data.OperationsRepository;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OperationLifecycleServiceTest {
    private final OperationsRepository repository = mock(OperationsRepository.class);
    private final OperationLifecycleService service = new OperationLifecycleService(repository);

    @Test
    void derivesReviewedWhenPublishedSessionHasNoCurrentFinalReport() {
        WorkSession session = session(WorkSessionStatus.PUBLISHED);
        assertThat(service.deriveStatus(List.of(session), 0, 0)).isEqualTo(WorkOperationStatus.REVIEWED);
    }

    @Test
    void derivesPublishedOnlyWhenEveryPublishedSessionHasFinalReportAndNoOpenIncident() {
        WorkSession published = session(WorkSessionStatus.PUBLISHED);
        WorkSession cancelled = session(WorkSessionStatus.CANCELLED);
        assertThat(service.deriveStatus(List.of(published, cancelled), 0, 1))
            .isEqualTo(WorkOperationStatus.PUBLISHED);
        assertThat(service.deriveStatus(List.of(published, cancelled), 1, 1))
            .isEqualTo(WorkOperationStatus.REVIEWED);
    }

    @Test
    void synchronizePersistsReportAwareStatus() {
        UUID operationId = UUID.randomUUID();
        WorkOperation operation = new WorkOperation();
        operation.setId(operationId);
        WorkSession published = session(WorkSessionStatus.PUBLISHED);
        when(repository.requireOperationForUpdate(operationId)).thenReturn(operation);
        when(repository.sessions(operationId)).thenReturn(List.of(published));
        when(repository.openIncidentCount(operationId)).thenReturn(0L);
        when(repository.finalizedPublicReportCount(operationId)).thenReturn(0L);

        service.synchronize(operationId);

        assertThat(operation.getStatus()).isEqualTo(WorkOperationStatus.REVIEWED);
        verify(repository).finalizedPublicReportCount(operationId);
    }

    private WorkSession session(WorkSessionStatus status) {
        WorkSession session = new WorkSession();
        session.setStatus(status);
        return session;
    }
}
