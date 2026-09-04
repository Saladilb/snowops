package com.snowops.service;

import com.snowops.data.TrackingRecords;

import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.CoverageStatus;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.OperationsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.model.CostCalculation;
import com.snowops.model.RoadSegment;
import com.snowops.model.SegmentCoverage;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.CoverageOverrideRequest;
import com.snowops.web.ApiModels.SessionReviewRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkSessionReviewServiceTest {
    @Mock SnowOpsRepository repository;
    @Mock WorkResultRepository resultRepository;
    @Mock OperationsRepository operationsRepository;
    @Mock ApiMapper mapper;
    @Mock CoverageService coverageService;
    @Mock CostCalculationService costCalculationService;
    @Mock OperationLifecycleService operationLifecycleService;
    @Mock TrackingRepository trackingRepository;
    @Mock ReportService reportService;
    @Mock AuditService auditService;
    @Mock DriverLinkService driverLinkService;
    @Mock DriverWebSessionService driverWebSessionService;

    private WorkSessionReviewService service;

    @BeforeEach
    void setUp() {
        lenient().when(trackingRepository.coverageRecalculationState(any(UUID.class)))
            .thenReturn(new TrackingRecords.CoverageRecalculationState(0, false));
        CoverageFinalizationService coverageFinalizationService = new CoverageFinalizationService(
            coverageService, costCalculationService, reportService, trackingRepository);
        service = new WorkSessionReviewService(repository, resultRepository, operationsRepository, mapper,
            coverageService, coverageFinalizationService, trackingRepository, reportService, auditService, new WorkSessionStateMachine(),
            driverLinkService, driverWebSessionService, new FinancialDecisionService(25, 10_000), operationLifecycleService);
    }

    @Test
    void adjustedAmountRequiresReason() {
        UUID id = UUID.randomUUID();
        WorkSession session = new WorkSession();
        session.setStatus(WorkSessionStatus.COMPLETED);
        CostCalculation cost = new CostCalculation();
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(session);
        when(resultRepository.cost(id)).thenReturn(Optional.of(cost));

        SessionReviewRequest request = new SessionReviewRequest(null, null, 10_000L, 9_000L, ApprovalStatus.ADJUSTED, "   ", true, "test review", 0L);

        assertThatThrownBy(() -> service.review(id, request, "admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("ADJUSTMENT_REASON_REQUIRED");
    }
    @Test
    void publishingRevokesDriverLinkAndFreezesSession() {
        UUID id = UUID.randomUUID();
        WorkSession session = new WorkSession();
        session.setStatus(WorkSessionStatus.REVIEWED);
        CostCalculation cost = new CostCalculation();
        cost.setApprovalStatus(ApprovalStatus.APPROVED);
        cost.setCalculatedAmountKopecks(100_000L);
        cost.setApprovedAmountKopecks(100_000L);
        cost.setApprovalBasisCalculatedKopecks(100_000L);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(session);
        when(resultRepository.cost(id)).thenReturn(Optional.of(cost));

        service.publish(id, "admin");

        verify(driverLinkService).revoke(org.mockito.ArgumentMatchers.eq(session), org.mockito.ArgumentMatchers.any());
        verify(driverWebSessionService).revokeForWorkSession(id);
        verify(reportService).publish(session, "admin");
        org.assertj.core.api.Assertions.assertThat(session.getStatus()).isEqualTo(WorkSessionStatus.PUBLISHED);
    }

    @Test
    void approvedAmountMustExactlyMatchCalculatedAmount() {
        UUID id = UUID.randomUUID();
        WorkSession session = new WorkSession();
        session.setStatus(WorkSessionStatus.COMPLETED);
        CostCalculation cost = new CostCalculation();
        cost.setCalculatedAmountKopecks(10_000_00L);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(session);
        when(resultRepository.cost(id)).thenReturn(Optional.of(cost));

        SessionReviewRequest request = new SessionReviewRequest(null, null, null, 70_000L, ApprovalStatus.APPROVED, null, true, "test review", 0L);

        assertThatThrownBy(() -> service.review(id, request, "admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("APPROVED_AMOUNT_MUST_MATCH_CALCULATED");
    }

    @Test
    void openDisputeBlocksReviewAndPublication() {
        UUID id = UUID.randomUUID();
        WorkSession completed = new WorkSession();
        completed.setId(id);
        completed.setStatus(WorkSessionStatus.COMPLETED);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(completed);
        when(operationsRepository.openDispute(id)).thenReturn(Optional.of(new com.snowops.model.FinancialDispute()));

        SessionReviewRequest request = new SessionReviewRequest(null, null, null, 0L, ApprovalStatus.APPROVED, null, true, "test review", 0L);

        assertThatThrownBy(() -> service.review(id, request, "admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("OPEN_FINANCIAL_DISPUTE");
        verify(reportService, never()).generateDrafts(completed);
    }


    @Test
    void openDisputeBlocksPublication() {
        UUID id = UUID.randomUUID();
        WorkSession reviewed = new WorkSession();
        reviewed.setId(id);
        reviewed.setStatus(WorkSessionStatus.REVIEWED);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(reviewed);
        when(operationsRepository.openDispute(id)).thenReturn(Optional.of(new com.snowops.model.FinancialDispute()));

        assertThatThrownBy(() -> service.publish(id, "admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("OPEN_FINANCIAL_DISPUTE");
        verify(reportService, never()).publish(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void finalReviewRevokesBootstrapAndCookieSessions() {
        UUID id = UUID.randomUUID();
        WorkSession session = new WorkSession();
        session.setId(id);
        session.setStatus(WorkSessionStatus.COMPLETED);
        CostCalculation cost = new CostCalculation();
        cost.setCalculatedAmountKopecks(100_000L);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(session);
        when(resultRepository.cost(id)).thenReturn(Optional.of(cost));

        service.review(id, new SessionReviewRequest(null, null, null, 1_000L, ApprovalStatus.APPROVED, null, true, "test review", 0L), "admin");

        verify(driverLinkService).revoke(org.mockito.ArgumentMatchers.eq(session), org.mockito.ArgumentMatchers.any());
        verify(driverWebSessionService).revokeForWorkSession(id);
    }

    @Test
    void manualCoverageOverrideRecordsAuthenticatedActor() {
        UUID sessionId = UUID.randomUUID();
        UUID roadId = UUID.randomUUID();
        WorkSession session = new WorkSession();
        session.setId(sessionId);
        session.setStatus(WorkSessionStatus.COMPLETED);
        RoadSegment road = new RoadSegment();
        road.setName("Центральная");
        SegmentCoverage coverage = new SegmentCoverage();
        coverage.setRoadSegment(road);
        coverage.setCoverageStatus(CoverageStatus.COVERED);
        coverage.setCoveragePercent(new java.math.BigDecimal("100.00"));
        coverage.setEvidenceScore(new java.math.BigDecimal("0.95"));
        when(repository.requireWorkSessionForUpdate(sessionId)).thenReturn(session);
        when(resultRepository.coverage(sessionId, roadId)).thenReturn(Optional.of(coverage));
        when(coverageService.override(eq(sessionId), eq(roadId), eq(CoverageStatus.NOT_COVERED),
            eq("Проезд был перекрыт"), eq("chairman"))).thenReturn(coverage);

        service.overrideCoverage(sessionId, roadId,
            new CoverageOverrideRequest(CoverageStatus.NOT_COVERED, "Проезд был перекрыт", 0L), "chairman");

        verify(coverageService).override(sessionId, roadId, CoverageStatus.NOT_COVERED,
            "Проезд был перекрыт", "chairman");
        verify(reportService).generateDrafts(session);
    }

    @Test
    void reviewSynchronizesPendingCoverageBeforeFinancialDecision() {
        UUID id = UUID.randomUUID();
        WorkSession session = new WorkSession();
        session.setId(id);
        session.setStatus(WorkSessionStatus.COMPLETED);
        CostCalculation cost = new CostCalculation();
        cost.setCalculatedAmountKopecks(100_000L);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(session);
        when(trackingRepository.coverageRecalculationState(id))
            .thenReturn(new TrackingRecords.CoverageRecalculationState(7, true));
        when(resultRepository.cost(id)).thenReturn(Optional.of(cost));

        service.review(id, new SessionReviewRequest(null, null, null, 1_000L, ApprovalStatus.APPROVED, null, true, "test review", 0L), "chairman");

        verify(coverageService).calculate(session);
        verify(costCalculationService).calculate(session);
        verify(reportService, org.mockito.Mockito.atLeastOnce()).generateDrafts(session);
        verify(trackingRepository).markImmediateCoverageRecalculated(eq(id), eq(7L), any());
        org.assertj.core.api.Assertions.assertThat(session.getCoverageRecalcRequestedAt()).isNull();
        org.assertj.core.api.Assertions.assertThat(session.getCoverageRecalculatedAt()).isNotNull();
    }


    @Test
    void unresolvedCorrectiveSessionBlocksPublication() {
        UUID id = UUID.randomUUID();
        WorkSession reviewed = new WorkSession();
        reviewed.setId(id);
        reviewed.setStatus(WorkSessionStatus.REVIEWED);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(reviewed);
        when(operationsRepository.unresolvedCorrectiveChildCount(id)).thenReturn(1L);

        assertThatThrownBy(() -> service.publish(id, "chairman"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("CORRECTIVE_SESSION_UNRESOLVED");
        verify(reportService, never()).publish(any(), any());
    }

    @Test
    void publishFailsClosedWhenCoverageIsStillDirty() {
        UUID id = UUID.randomUUID();
        WorkSession session = new WorkSession();
        session.setId(id);
        session.setStatus(WorkSessionStatus.REVIEWED);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(session);
        when(trackingRepository.coverageRecalculationState(id))
            .thenReturn(new TrackingRecords.CoverageRecalculationState(8, true));

        assertThatThrownBy(() -> service.publish(id, "chairman"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("COVERAGE_RECALCULATION_PENDING");
        verify(reportService, never()).publish(any(), any());
    }

    @Test
    void firstLargeAdjustmentFreezesDriverInputBeforeSecondApproval() {
        UUID id = UUID.randomUUID();
        WorkSession session = new WorkSession();
        session.setId(id);
        session.setStatus(WorkSessionStatus.COMPLETED);
        CostCalculation cost = new CostCalculation();
        cost.setCalculatedAmountKopecks(100_000L);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(session);
        when(resultRepository.cost(id)).thenReturn(Optional.of(cost));

        service.review(id, new SessionReviewRequest(null, null, null, 2_000L, ApprovalStatus.ADJUSTED, "Дополнительный вывоз снега", true, "test review", 0L), "first-admin");

        verify(driverLinkService).revoke(eq(session), any());
        verify(driverWebSessionService).revokeForWorkSession(id);
        verify(reportService).generateDrafts(session);
        org.assertj.core.api.Assertions.assertThat(cost.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING_REVIEW);
        org.assertj.core.api.Assertions.assertThat(session.getStatus()).isEqualTo(WorkSessionStatus.REVIEWED);
    }

    @Test
    void contractorClaimCannotChangeAfterReviewStarted() {
        UUID id = UUID.randomUUID();
        WorkSession session = new WorkSession();
        session.setId(id);
        session.setStatus(WorkSessionStatus.REVIEWED);
        CostCalculation cost = new CostCalculation();
        cost.setCalculatedAmountKopecks(100_000L);
        cost.setContractorClaimedAmountKopecks(90_000L);
        when(repository.requireWorkSessionForUpdate(id)).thenReturn(session);
        when(resultRepository.cost(id)).thenReturn(Optional.of(cost));

        SessionReviewRequest request = new SessionReviewRequest(null, null, 2_000L, 1_000L, ApprovalStatus.APPROVED, null, true, "test review", 0L);

        assertThatThrownBy(() -> service.review(id, request, "second-admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("CONTRACTOR_CLAIM_IMMUTABLE_AFTER_REVIEW");
        verify(reportService, never()).generateDrafts(any());
    }

}
