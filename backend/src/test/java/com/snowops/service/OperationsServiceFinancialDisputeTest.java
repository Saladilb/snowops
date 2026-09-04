package com.snowops.service;

import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.ClaimStatus;
import com.snowops.common.DomainEnums.FinancialDisputeStatus;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.CostCalculation;
import com.snowops.model.FinancialDispute;
import com.snowops.model.WorkSession;
import com.snowops.web.OperationApiModels.FinancialDisputeResolveRequest;
import com.snowops.web.OperationApiModels.ContractorClaimRequest;
import com.snowops.web.OperationApiModels.FinancialDisputeRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OperationsServiceFinancialDisputeTest {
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
    private WorkSession session;
    private CostCalculation cost;
    private FinancialDispute dispute;

    @BeforeEach
    void setUp() {
        service = new OperationsService(operations, repository, results, audit, notifications, reportService, driverLinkService, driverWebSessionService, coverageFinalizationService, new FinancialDecisionService(25, 10_000), new WorkSessionStateMachine(), operationLifecycleService);
        session = new WorkSession();
        session.setId(UUID.randomUUID());
        session.setStatus(WorkSessionStatus.COMPLETED);
        cost = new CostCalculation();
        cost.setWorkSession(session);
        cost.setCalculatedAmountKopecks(100_000_00L);
        cost.setApprovalStatus(ApprovalStatus.PENDING_REVIEW);
        cost.setClaimStatus(ClaimStatus.DISPUTED);
        dispute = new FinancialDispute();
        dispute.setId(UUID.randomUUID());
        dispute.setWorkSession(session);
        dispute.setClaimedAmountKopecks(130_000_00L);
        dispute.setRaisedBy("contractor");
        dispute.setReason("Не согласен с расчётом");

        when(operations.requireDisputeForUpdate(dispute.getId())).thenReturn(dispute);
        when(repository.requireWorkSessionForUpdate(session.getId())).thenReturn(session);
        when(results.cost(session.getId())).thenReturn(Optional.of(cost));
    }

    @Test
    void acceptedDisputeAtomicallyUpdatesApprovedAmount() {
        dispute.setStatus(FinancialDisputeStatus.OPEN);

        service.resolveDispute(dispute.getId(),
            new FinancialDisputeResolveRequest(FinancialDisputeStatus.RESOLVED, "Подтверждено документами", 105_000L, 0L),
            "admin-1");

        assertThat(dispute.getStatus()).isEqualTo(FinancialDisputeStatus.RESOLVED);
        assertThat(dispute.getResolvedAmountKopecks()).isEqualTo(105_000_00L);
        assertThat(cost.getApprovedAmountKopecks()).isEqualTo(105_000_00L);
        assertThat(cost.getApprovalStatus()).isEqualTo(ApprovalStatus.ADJUSTED);
        assertThat(cost.getAdjustmentReason()).isEqualTo("Подтверждено документами");
        assertThat(cost.getClaimStatus()).isEqualTo(ClaimStatus.ACCEPTED);
        assertThat(session.getStatus()).isEqualTo(WorkSessionStatus.REVIEWED);
        assertThat(cost.getApprovalBasisCalculatedKopecks()).isEqualTo(cost.getCalculatedAmountKopecks());
    }

    @Test
    void largeAdjustmentRequiresDifferentSecondApprover() {
        dispute.setStatus(FinancialDisputeStatus.OPEN);

        service.resolveDispute(dispute.getId(),
            new FinancialDisputeResolveRequest(FinancialDisputeStatus.RESOLVED, "Дополнительный объём", 140_000L, 0L),
            "admin-1");

        assertThat(dispute.getStatus()).isEqualTo(FinancialDisputeStatus.PENDING_SECOND_APPROVAL);
        assertThat(cost.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING_REVIEW);
        assertThat(cost.isSecondApprovalRequired()).isTrue();
        assertThat(cost.getFirstApprovedBy()).isEqualTo("admin-1");
        assertThat(session.getStatus()).isEqualTo(WorkSessionStatus.REVIEWED);
        verify(driverLinkService).revoke(org.mockito.ArgumentMatchers.eq(session), org.mockito.ArgumentMatchers.any());
        verify(driverWebSessionService).revokeForWorkSession(session.getId());
        verify(reportService).generateDrafts(session);

        assertThatThrownBy(() -> service.resolveDispute(dispute.getId(),
            new FinancialDisputeResolveRequest(FinancialDisputeStatus.RESOLVED, null, 140_000L, 0L), "admin-1"))
            .isInstanceOf(DomainException.class)
            .hasMessageContaining("другой пользователь");

        service.resolveDispute(dispute.getId(),
            new FinancialDisputeResolveRequest(FinancialDisputeStatus.RESOLVED, null, 140_000L, 0L), "admin-2");

        assertThat(dispute.getStatus()).isEqualTo(FinancialDisputeStatus.RESOLVED);
        assertThat(dispute.getResolution()).isEqualTo("Дополнительный объём");
        assertThat(cost.getApprovedAmountKopecks()).isEqualTo(140_000_00L);
        assertThat(cost.getApprovalStatus()).isEqualTo(ApprovalStatus.ADJUSTED);
        assertThat(cost.getSecondApprovedBy()).isEqualTo("admin-2");
        assertThat(cost.getClaimStatus()).isEqualTo(ClaimStatus.ACCEPTED);
        verify(reportService, org.mockito.Mockito.atLeastOnce()).generateDrafts(session);
    }

    @Test
    void rejectingDisputeRequiresReason() {
        dispute.setStatus(FinancialDisputeStatus.OPEN);

        assertThatThrownBy(() -> service.resolveDispute(dispute.getId(),
            new FinancialDisputeResolveRequest(FinancialDisputeStatus.REJECTED, "  ", null, 0L), "admin-2"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("DISPUTE_RESOLUTION_REQUIRED");
    }

    @Test
    void rejectingNewDisputeDoesNotEraseExistingApprovalAudit() {
        dispute.setStatus(FinancialDisputeStatus.OPEN);
        cost.setApprovalStatus(ApprovalStatus.APPROVED);
        cost.setApprovedAmountKopecks(cost.getCalculatedAmountKopecks());
        cost.setFirstApprovedBy("previous-admin");

        service.resolveDispute(dispute.getId(),
            new FinancialDisputeResolveRequest(FinancialDisputeStatus.REJECTED, "Документы не представлены", null, 0L),
            "admin-2");

        assertThat(cost.getApprovedAmountKopecks()).isEqualTo(cost.getCalculatedAmountKopecks());
        assertThat(cost.getApprovalStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(cost.getFirstApprovedBy()).isEqualTo("previous-admin");
        assertThat(cost.getClaimStatus()).isEqualTo(ClaimStatus.REJECTED);
        verify(reportService).generateDrafts(session);
    }
    @Test
    void contractorCannotChangeFinanceAfterAdministrativeReview() {
        session.setStatus(WorkSessionStatus.REVIEWED);
        when(repository.requireWorkSessionForUpdate(session.getId())).thenReturn(session);

        assertThatThrownBy(() -> service.submitClaim(session.getId(), new ContractorClaimRequest(110_000L, null), "contractor"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("CONTRACTOR_FINANCE_WINDOW_CLOSED");

        assertThatThrownBy(() -> service.openDispute(session.getId(),
            new FinancialDisputeRequest(110_000L, "Новая претензия"), "contractor"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("CONTRACTOR_FINANCE_WINDOW_CLOSED");
    }

}
