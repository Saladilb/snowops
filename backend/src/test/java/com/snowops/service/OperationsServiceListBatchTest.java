package com.snowops.service;

import com.snowops.common.DomainEnums.WorkOperationStatus;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.Settlement;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OperationsServiceListBatchTest {
    @Mock OperationsRepository operations;
    @Mock SnowOpsRepository repository;
    @Mock WorkResultRepository results;
    @Mock AuditService audit;
    @Mock NotificationService notifications;
    @Mock ReportService reportService;
    @Mock DriverLinkService driverLinkService;
    @Mock DriverWebSessionService driverWebSessionService;
    @Mock CoverageFinalizationService coverageFinalizationService;
    @Mock OperationLifecycleService operationLifecycleService;

    @Test
    void operationListUsesBatchQueriesInsteadOfPerOperationLookups() {
        UUID settlementId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();

        Settlement settlement = new Settlement();
        settlement.setId(settlementId);
        settlement.setName("Посёлок");

        WorkOperation operation = new WorkOperation();
        operation.setId(operationId);
        operation.setSettlement(settlement);
        operation.setStatus(WorkOperationStatus.PLANNED);
        operation.setReason("Плановая уборка");

        WorkSession session = new WorkSession();
        session.setId(sessionId);
        session.setOperation(operation);

        when(repository.require(Settlement.class, settlementId)).thenReturn(settlement);
        when(operations.operations(settlementId, 100)).thenReturn(List.of(operation));
        when(operations.sessionsForSettlementOperations(settlementId)).thenReturn(List.of(session));
        when(operations.operationSummaries(settlementId)).thenReturn(Map.of(operationId,
            new OperationsRepository.OperationSummary(12_300L, 11_000L, 1, 0, 2, 1)));

        OperationsService service = service();
        var views = service.list(settlementId);

        assertThat(views).singleElement().satisfies(view -> {
            assertThat(view.id()).isEqualTo(operationId);
            assertThat(view.workSessionIds()).containsExactly(sessionId);
            assertThat(view.activeSessions()).isEqualTo(1);
            assertThat(view.openIncidents()).isEqualTo(2);
            assertThat(view.openFinancialDisputes()).isEqualTo(1);
        });
        verify(operations, never()).sessions(operationId);
        verify(operations, never()).operationAmounts(operationId);
        verify(operations, never()).openIncidentCount(operationId);
    }

    private OperationsService service() {
        return new OperationsService(operations, repository, results, audit, notifications, reportService,
            driverLinkService, driverWebSessionService, coverageFinalizationService,
            new FinancialDecisionService(25, 10_000), new WorkSessionStateMachine(), operationLifecycleService);
    }
}
