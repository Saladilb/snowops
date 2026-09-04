package com.snowops.service;

import com.snowops.common.DomainException;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.Settlement;
import com.snowops.web.OperationApiModels.SeasonBudgetRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OperationsServiceBudgetTest {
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
    void rejectsOverlappingSeasonBudgetBeforeInsert() {
        UUID settlementId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setId(settlementId);
        LocalDate start = LocalDate.of(2026, 10, 1);
        LocalDate end = LocalDate.of(2027, 4, 30);
        when(repository.require(Settlement.class, settlementId)).thenReturn(settlement);
        when(operations.hasOverlappingSeasonBudget(settlementId, start, end)).thenReturn(true);
        OperationsService service = new OperationsService(operations, repository, results, audit, notifications, reportService, driverLinkService, driverWebSessionService, coverageFinalizationService, new FinancialDecisionService(25, 10_000), new WorkSessionStateMachine(), operationLifecycleService);

        assertThatThrownBy(() -> service.createBudget(new SeasonBudgetRequest(settlementId, start, end, 1_000_000, 80)))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("SEASON_BUDGET_PERIOD_OVERLAP");

        verifyNoMoreInteractions(audit, notifications);
    }
}
