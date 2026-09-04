package com.snowops.service;

import com.snowops.common.DomainException;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.web.OperationApiModels.WorkOperationRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class OperationsServiceInputBoundsTest {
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

    private OperationsService service;

    @BeforeEach
    void setUp() {
        service = new OperationsService(operations, repository, results, audit, notifications, reportService,
            driverLinkService, driverWebSessionService, coverageFinalizationService,
            new FinancialDecisionService(25, 10_000), new WorkSessionStateMachine(), operationLifecycleService);
    }

    @Test
    void rejectsResponseSlaLongerThanWeekDefensively() {
        WorkOperationRequest request = new WorkOperationRequest(UUID.randomUUID(), null, null,
            "Уборка после снегопада", 10_081, 100_000L);

        assertThatThrownBy(() -> service.create(request, "admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("RESPONSE_SLA_INVALID");

        verifyNoInteractions(repository, operations, audit, notifications);
    }
}
