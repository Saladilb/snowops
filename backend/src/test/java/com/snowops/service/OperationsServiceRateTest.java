package com.snowops.service;

import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainException;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.Contractor;
import com.snowops.model.Organization;
import com.snowops.web.OperationApiModels.ContractorRateRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OperationsServiceRateTest {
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
    private UUID contractorId;

    @BeforeEach
    void setUp() {
        service = new OperationsService(operations, repository, results, audit, notifications, reportService, driverLinkService, driverWebSessionService, coverageFinalizationService, new FinancialDecisionService(25, 10_000), new WorkSessionStateMachine(), operationLifecycleService);
        contractorId = UUID.randomUUID();
        Contractor contractor = new Contractor();
        contractor.setId(contractorId);
        Organization organization = new Organization();
        organization.setId(UUID.randomUUID());
        contractor.setOrganization(organization);
        when(repository.require(Contractor.class, contractorId)).thenReturn(contractor);
    }

    @Test
    void hourlyTariffRequiresPositiveHourlyRate() {
        ContractorRateRequest request = request(BillingMode.HOURLY, 0, 0);

        assertThatThrownBy(() -> service.createRate(request))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("HOURLY_RATE_REQUIRED");

        verifyNoInteractions(operations);
    }

    @Test
    void fixedTariffRequiresPositiveFixedFee() {
        ContractorRateRequest request = request(BillingMode.FIXED, 0, 0);

        assertThatThrownBy(() -> service.createRate(request))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("FIXED_FEE_REQUIRED");

        verifyNoInteractions(operations);
    }


    @Test
    void rejectsNegativeRateLimitsDefensively() {
        ContractorRateRequest request = new ContractorRateRequest(contractorId, null,
            Instant.parse("2026-01-01T00:00:00Z"), null, BillingMode.HOURLY,
            1_000, 0, -1, 0, 10000, "22:00", "06:00");

        assertThatThrownBy(() -> service.createRate(request))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("RATE_LIMITS_INVALID");

        verifyNoInteractions(operations);
    }

    @Test
    void flushesValidRateSoConcurrentOverlapFailsInsideRequest() {
        service.createRate(request(BillingMode.HOURLY, 1_000, 0));

        verify(operations).save(any());
        verify(operations).flush();
    }

    private ContractorRateRequest request(BillingMode mode, long hourly, long fixed) {
        return new ContractorRateRequest(contractorId, null, Instant.parse("2026-01-01T00:00:00Z"), null,
            mode, hourly, fixed, 0, 0, 10000, "22:00", "06:00");
    }
}
