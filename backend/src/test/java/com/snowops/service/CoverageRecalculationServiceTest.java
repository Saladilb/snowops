package com.snowops.service;

import com.snowops.data.TrackingRecords;

import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.TrackingRecords.CoverageRecalculationClaim;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CoverageRecalculationServiceTest {
    @Mock TrackingRepository trackingRepository;
    @Mock SnowOpsRepository repository;
    @Mock CoverageService coverageService;
    @Mock CostCalculationService costCalculationService;
    @Mock ReportService reportService;
    @Mock PlatformTransactionManager transactionManager;

    private CoverageRecalculationService service;

    @BeforeEach
    void setUp() {
        service = new CoverageRecalculationService(trackingRepository, repository, coverageService,
            costCalculationService, reportService, transactionManager, 25, 30, 300);
    }


    @Test
    void rejectsDisabledWorkerBatchAtStartup() {
        assertThatThrownBy(() -> new CoverageRecalculationService(trackingRepository, repository, coverageService,
            costCalculationService, reportService, transactionManager, 0, 30, 300))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void staleOrInvalidatedClaimCannotMutateCoverage() {
        UUID sessionId = UUID.randomUUID();
        CoverageRecalculationClaim claim = new CoverageRecalculationClaim(sessionId, 4);
        WorkSession session = new WorkSession();
        session.setId(sessionId);
        session.setStatus(WorkSessionStatus.COMPLETED);
        when(repository.requireWorkSessionForUpdate(sessionId)).thenReturn(session);
        when(trackingRepository.coverageClaimIsCurrent(eq(sessionId), anyString(), eq(4L))).thenReturn(false);

        service.recalculate(claim);

        verify(coverageService, never()).calculate(session);
        verify(costCalculationService, never()).calculate(session);
        verify(reportService, never()).generateDrafts(session);
        verify(trackingRepository).releaseCoverageClaim(eq(sessionId), anyString());
    }

    @Test
    void reviewedSessionCannotBeChangedByDelayedWorker() {
        UUID sessionId = UUID.randomUUID();
        CoverageRecalculationClaim claim = new CoverageRecalculationClaim(sessionId, 5);
        WorkSession session = new WorkSession();
        session.setId(sessionId);
        session.setStatus(WorkSessionStatus.REVIEWED);
        when(repository.requireWorkSessionForUpdate(sessionId)).thenReturn(session);
        when(trackingRepository.coverageClaimIsCurrent(eq(sessionId), anyString(), eq(5L))).thenReturn(true);

        service.recalculate(claim);

        verify(coverageService, never()).calculate(session);
        verify(costCalculationService, never()).calculate(session);
        verify(reportService, never()).generateDrafts(session);
        verify(trackingRepository).releaseCoverageClaim(eq(sessionId), anyString());
    }
}
