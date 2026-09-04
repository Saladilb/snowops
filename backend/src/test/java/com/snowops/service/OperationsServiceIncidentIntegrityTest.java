package com.snowops.service;

import com.snowops.common.DomainEnums.IncidentType;
import com.snowops.common.DomainEnums.WorkOperationStatus;
import com.snowops.common.DomainException;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.WorkOperation;
import com.snowops.web.OperationApiModels.IncidentRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OperationsServiceIncidentIntegrityTest {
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
    void rejectsLatitudeWithoutLongitude() {
        UUID operationId = UUID.randomUUID();
        WorkOperation operation = new WorkOperation();
        operation.setId(operationId);
        operation.setStatus(WorkOperationStatus.PLANNED);
        when(operations.requireOperationForUpdate(operationId)).thenReturn(operation);

        IncidentRequest request = new IncidentRequest(null, IncidentType.OTHER,
            "Препятствие на дороге", 55.8, null, null);

        assertThatThrownBy(() -> service.addIncident(operationId, request, "admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("INCIDENT_COORDINATES_INCOMPLETE");
        verify(operations, never()).save(org.mockito.ArgumentMatchers.any());
    }
}
