package com.snowops.service;

import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainException;
import com.snowops.model.CostCalculation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FinancialDecisionServiceTest {
    private final FinancialDecisionService service = new FinancialDecisionService(25, 10_000);

    @Test
    void changingDecisionAfterSecondApprovalStartsNewApprovalRound() {
        CostCalculation cost = new CostCalculation();
        cost.setCalculatedAmountKopecks(100_000_00L);

        var first = service.validate(ApprovalStatus.ADJUSTED, 140_000_00L,
            cost.getCalculatedAmountKopecks(), "Дополнительный объём");
        assertThat(service.apply(cost, first, "admin-1"))
            .isEqualTo(FinancialDecisionService.Result.PENDING_SECOND);
        assertThat(service.apply(cost, first, "admin-2"))
            .isEqualTo(FinancialDecisionService.Result.SECOND_CONFIRMED);
        assertThat(cost.getSecondApprovedBy()).isEqualTo("admin-2");

        var changed = service.validate(ApprovalStatus.ADJUSTED, 150_000_00L,
            cost.getCalculatedAmountKopecks(), "Другой объём");
        assertThat(service.apply(cost, changed, "admin-3"))
            .isEqualTo(FinancialDecisionService.Result.PENDING_SECOND);
        assertThat(cost.getFirstApprovedBy()).isEqualTo("admin-3");
        assertThat(cost.getSecondApprovedBy()).isNull();
        assertThat(cost.getSecondApprovedAt()).isNull();
        assertThat(cost.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING_REVIEW);
    }

    @Test
    void changedCalculatedBasisInvalidatesExistingApproval() {
        CostCalculation cost = new CostCalculation();
        cost.setCalculatedAmountKopecks(100_000_00L);
        var decision = service.validate(ApprovalStatus.APPROVED, 100_000_00L,
            cost.getCalculatedAmountKopecks(), null);
        service.apply(cost, decision, "admin-1");
        assertThat(service.isBoundToCurrentCalculation(cost)).isTrue();

        cost.setCalculatedAmountKopecks(101_000_00L);
        assertThat(service.isBoundToCurrentCalculation(cost)).isFalse();
    }

    @Test
    void clearingPendingDecisionReturnsCostToDraft() {
        CostCalculation cost = new CostCalculation();
        cost.setCalculatedAmountKopecks(100_000_00L);
        var decision = service.validate(ApprovalStatus.ADJUSTED, 140_000_00L,
            cost.getCalculatedAmountKopecks(), "Причина");
        service.apply(cost, decision, "admin-1");

        service.clearPending(cost);

        assertThat(cost.getApprovalStatus()).isEqualTo(ApprovalStatus.DRAFT);
        assertThat(cost.getApprovedAmountKopecks()).isNull();
        assertThat(cost.getApprovalBasisCalculatedKopecks()).isNull();
        assertThat(cost.isSecondApprovalRequired()).isFalse();
    }

    @Test
    void sameUserCannotConfirmLargeDecision() {
        CostCalculation cost = new CostCalculation();
        cost.setCalculatedAmountKopecks(100_000_00L);
        var decision = service.validate(ApprovalStatus.ADJUSTED, 140_000_00L,
            cost.getCalculatedAmountKopecks(), "Причина");
        service.apply(cost, decision, "admin-1");

        assertThatThrownBy(() -> service.apply(cost, decision, "admin-1"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("SECOND_APPROVER_MUST_DIFFER");
    }
}
