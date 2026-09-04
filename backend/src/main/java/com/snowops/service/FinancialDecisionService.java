package com.snowops.service;

import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.UserAccessRepository;
import com.snowops.model.CostCalculation;
import com.snowops.model.UserAccount;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Single source of truth for financial decisions and two-person approval.
 * Approval is bound to the exact calculated basis, amount, reason and aggregate
 * operation exposure so a large adjustment cannot be split into smaller rows.
 */
@Service
public class FinancialDecisionService {
    private final UserAccessRepository users;
    private final int secondApprovalThresholdPercent;
    private final long secondApprovalThresholdKopecks;

    @Autowired
    public FinancialDecisionService(
        UserAccessRepository users,
        @Value("${snowops.finance.second-approval-threshold-percent:25}") int secondApprovalThresholdPercent,
        @Value("${snowops.finance.second-approval-threshold-rub:10000}") long secondApprovalThresholdRub
    ) {
        this.users = users;
        this.secondApprovalThresholdPercent = Math.max(0, secondApprovalThresholdPercent);
        this.secondApprovalThresholdKopecks = MoneySupport.rublesToKopecks(Math.max(0, secondApprovalThresholdRub));
    }

    /** Source-only/test constructor retained for isolated policy tests. */
    public FinancialDecisionService(int secondApprovalThresholdPercent, long secondApprovalThresholdRub) {
        this.users = null;
        this.secondApprovalThresholdPercent = Math.max(0, secondApprovalThresholdPercent);
        this.secondApprovalThresholdKopecks = MoneySupport.rublesToKopecks(Math.max(0, secondApprovalThresholdRub));
    }

    public Decision validate(ApprovalStatus status, Long approvedKopecks, long calculatedKopecks, String reason) {
        return validate(status, approvedKopecks, calculatedKopecks, reason, 0L);
    }

    public Decision validate(ApprovalStatus status, Long approvedKopecks, long calculatedKopecks,
                             String reason, long priorOperationExposureKopecks) {
        if (status == null || status == ApprovalStatus.DRAFT || status == ApprovalStatus.PENDING_REVIEW) {
            throw DomainException.badRequest("REVIEW_DECISION_REQUIRED",
                "При проверке выберите: утвердить, скорректировать или отклонить расчёт.");
        }
        String normalizedReason = normalize(reason);
        if ((status == ApprovalStatus.APPROVED || status == ApprovalStatus.ADJUSTED) && approvedKopecks == null) {
            throw DomainException.badRequest("APPROVED_AMOUNT_REQUIRED",
                "Для утверждения или корректировки укажите итоговую сумму.");
        }
        if (approvedKopecks != null && approvedKopecks < 0) {
            throw DomainException.badRequest("APPROVED_AMOUNT_INVALID", "Итоговая сумма не может быть отрицательной.");
        }
        if (status == ApprovalStatus.ADJUSTED && normalizedReason == null) {
            throw DomainException.badRequest("ADJUSTMENT_REASON_REQUIRED",
                "Для скорректированной суммы обязательно укажите причину.");
        }
        if (status == ApprovalStatus.APPROVED && !Objects.equals(approvedKopecks, calculatedKopecks)) {
            throw DomainException.badRequest("APPROVED_AMOUNT_MUST_MATCH_CALCULATED",
                "Для статуса APPROVED итоговая сумма должна точно совпадать с расчётной. Любое отличие оформляется как ADJUSTED с причиной.");
        }
        if (status == ApprovalStatus.ADJUSTED && Objects.equals(approvedKopecks, calculatedKopecks)) {
            throw DomainException.badRequest("ADJUSTED_AMOUNT_MUST_DIFFER",
                "Статус ADJUSTED используется только когда итоговая сумма отличается от расчётной.");
        }
        Long delta = approvedKopecks == null ? null : approvedKopecks - calculatedKopecks;
        long priorExposure = Math.max(0L, priorOperationExposureKopecks);
        long absoluteDelta = delta == null ? 0L : absolute(delta);
        boolean individuallyLarge = status == ApprovalStatus.ADJUSTED && delta != null
            && isLargeAdjustment(calculatedKopecks, delta);
        boolean cumulativeLarge = status == ApprovalStatus.ADJUSTED && delta != null
            && secondApprovalThresholdKopecks > 0
            && saturatedAdd(priorExposure, absoluteDelta) >= secondApprovalThresholdKopecks;
        boolean requiresSecond = individuallyLarge || cumulativeLarge;
        return new Decision(status, approvedKopecks, delta, normalizedReason, calculatedKopecks,
            requiresSecond, priorExposure, secondApprovalThresholdKopecks, cumulativeLarge && !individuallyLarge);
    }

    public Result apply(CostCalculation cost, Decision decision, String username) {
        Actor actor = actor(username);
        boolean same = sameDecision(cost, decision);

        if (decision.requiresSecondApproval()) {
            if (same && cost.isSecondApprovalRequired() && cost.getFirstApprovedBy() != null
                && cost.getSecondApprovedAt() == null) {
                if (sameUser(cost.getFirstApprovedByUserId(), cost.getFirstApprovedBy(), actor)) {
                    throw DomainException.conflict("SECOND_APPROVER_MUST_DIFFER",
                        "Крупную финансовую корректировку должен подтвердить другой ответственный пользователь.");
                }
                cost.setSecondApprovedBy(actor.name());
                cost.setSecondApprovedByUserId(actor.id());
                cost.setSecondApprovedAt(Instant.now());
                cost.setApprovalStatus(decision.status());
                return Result.SECOND_CONFIRMED;
            }
            if (same && cost.isSecondApprovalRequired() && cost.getSecondApprovedAt() != null
                && cost.getApprovalStatus() == decision.status()) {
                return Result.ALREADY_FINAL;
            }

            bindDecision(cost, decision);
            cost.setFirstApprovedBy(actor.name());
            cost.setFirstApprovedByUserId(actor.id());
            cost.setFirstApprovedAt(Instant.now());
            cost.setSecondApprovalRequired(true);
            cost.setSecondApprovedBy(null);
            cost.setSecondApprovedByUserId(null);
            cost.setSecondApprovedAt(null);
            cost.setApprovalStatus(ApprovalStatus.PENDING_REVIEW);
            return Result.PENDING_SECOND;
        }

        bindDecision(cost, decision);
        cost.setFirstApprovedBy(actor.name());
        cost.setFirstApprovedByUserId(actor.id());
        cost.setFirstApprovedAt(Instant.now());
        cost.setSecondApprovalRequired(false);
        cost.setSecondApprovedBy(null);
        cost.setSecondApprovedByUserId(null);
        cost.setSecondApprovedAt(null);
        cost.setApprovalStatus(decision.status());
        return Result.FINAL;
    }

    public void clearPending(CostCalculation cost) {
        if (cost.getApprovalStatus() != ApprovalStatus.PENDING_REVIEW || !cost.isSecondApprovalRequired()) return;
        clearDecision(cost);
    }

    public void invalidate(CostCalculation cost) {
        clearDecision(cost);
        cost.setClaimStatus(cost.getContractorClaimedAmountKopecks() == null
            ? com.snowops.common.DomainEnums.ClaimStatus.NOT_SUBMITTED
            : com.snowops.common.DomainEnums.ClaimStatus.SUBMITTED);
    }

    public boolean isBoundToCurrentCalculation(CostCalculation cost) {
        return cost.getApprovalBasisCalculatedKopecks() != null
            && cost.getApprovalBasisCalculatedKopecks() == cost.getCalculatedAmountKopecks();
    }

    private void clearDecision(CostCalculation cost) {
        cost.setApprovedAmountKopecks(null);
        cost.setApprovalDeltaKopecks(null);
        cost.setApprovalBasisCalculatedKopecks(null);
        cost.setAdjustmentReason(null);
        cost.setFirstApprovedBy(null);
        cost.setFirstApprovedByUserId(null);
        cost.setFirstApprovedAt(null);
        cost.setSecondApprovalRequired(false);
        cost.setSecondApprovedBy(null);
        cost.setSecondApprovedByUserId(null);
        cost.setSecondApprovedAt(null);
        cost.setApprovalScopeExposureKopecks(0L);
        cost.setApprovalThresholdKopecks(null);
        cost.setSplitGuardTriggered(false);
        cost.setApprovalStatus(ApprovalStatus.DRAFT);
    }

    private void bindDecision(CostCalculation cost, Decision decision) {
        cost.setApprovedAmountKopecks(decision.approvedAmountKopecks());
        cost.setApprovalDeltaKopecks(decision.deltaKopecks());
        cost.setApprovalBasisCalculatedKopecks(decision.calculatedBasisKopecks());
        cost.setAdjustmentReason(decision.status() == ApprovalStatus.ADJUSTED ? decision.reason() : null);
        cost.setApprovalScopeExposureKopecks(decision.priorOperationExposureKopecks());
        cost.setApprovalThresholdKopecks(decision.thresholdKopecks());
        cost.setSplitGuardTriggered(decision.splitGuardTriggered());
    }

    private boolean sameDecision(CostCalculation cost, Decision decision) {
        return Objects.equals(cost.getApprovedAmountKopecks(), decision.approvedAmountKopecks())
            && Objects.equals(cost.getApprovalDeltaKopecks(), decision.deltaKopecks())
            && Objects.equals(cost.getApprovalBasisCalculatedKopecks(), decision.calculatedBasisKopecks())
            && Objects.equals(cost.getApprovalScopeExposureKopecks(), decision.priorOperationExposureKopecks())
            && Objects.equals(cost.getApprovalThresholdKopecks(), decision.thresholdKopecks())
            && cost.isSplitGuardTriggered() == decision.splitGuardTriggered()
            && Objects.equals(normalize(cost.getAdjustmentReason()),
                decision.status() == ApprovalStatus.ADJUSTED ? decision.reason() : null);
    }

    private boolean sameUser(UUID storedId, String storedName, Actor actor) {
        if (storedId != null && actor.id() != null) return storedId.equals(actor.id());
        return storedName != null && storedName.equalsIgnoreCase(actor.name());
    }

    private boolean isLargeAdjustment(long calculated, long delta) {
        long absolute = absolute(delta);
        if (absolute >= secondApprovalThresholdKopecks) return true;
        if (calculated <= 0) return absolute > 0;
        return absolute * 100L >= calculated * secondApprovalThresholdPercent;
    }

    private long saturatedAdd(long left, long right) {
        try { return Math.addExact(left, right); }
        catch (ArithmeticException exception) { return Long.MAX_VALUE; }
    }

    private long absolute(long value) { return value == Long.MIN_VALUE ? Long.MAX_VALUE : Math.abs(value); }
    private String normalize(String value) { return value == null || value.isBlank() ? null : value.trim(); }

    private Actor actor(String username) {
        String name = username == null || username.isBlank() ? "admin" : username.trim();
        if (users == null) return new Actor(null, name);
        UserAccount user = users.userAccountByUsername(name).orElseThrow(() ->
            DomainException.conflict("FINANCIAL_ACTOR_IDENTITY_MISSING",
                "Не удалось привязать финансовое решение к стабильному идентификатору пользователя."));
        return new Actor(user.getId(), user.getUsername());
    }

    private record Actor(UUID id, String name) {}

    public record Decision(ApprovalStatus status, Long approvedAmountKopecks, Long deltaKopecks,
                           String reason, long calculatedBasisKopecks, boolean requiresSecondApproval,
                           long priorOperationExposureKopecks, long thresholdKopecks,
                           boolean splitGuardTriggered) {}

    public enum Result { PENDING_SECOND, SECOND_CONFIRMED, FINAL, ALREADY_FINAL }
}
