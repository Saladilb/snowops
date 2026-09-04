package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.NotificationEventCategory;
import com.snowops.common.DomainEnums.SeasonAdjustmentStatus;
import com.snowops.common.DomainEnums.SeasonStatus;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SeasonAdjustmentRepository;
import com.snowops.data.UserAccessRepository;
import com.snowops.model.SeasonAdjustment;
import com.snowops.model.SeasonBudget;
import com.snowops.model.UserAccount;
import com.snowops.web.OperationApiModels.SeasonAdjustmentRequest;
import com.snowops.web.OperationApiModels.SeasonAdjustmentReviewRequest;
import com.snowops.web.OperationApiModels.SeasonAdjustmentView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

@Service
public class SeasonAdjustmentService {
    private static final long MAX_ABSOLUTE_KOPECKS = 1_000_000_000_000L;
    private final OperationsRepository operations;
    private final SeasonAdjustmentRepository adjustments;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SnowOpsTime time;
    private final UserAccessRepository users;
    private final long secondApprovalThresholdKopecks;

    public SeasonAdjustmentService(OperationsRepository operations, SeasonAdjustmentRepository adjustments,
                                   AuditService audit, NotificationService notifications, SnowOpsTime time,
                                   UserAccessRepository users,
                                   @Value("${snowops.seasons.adjustment-second-approval-threshold-rub:100000}") long thresholdRub) {
        this.operations = operations; this.adjustments = adjustments; this.audit = audit;
        this.notifications = notifications; this.time = time; this.users = users;
        this.secondApprovalThresholdKopecks = Math.multiplyExact(Math.max(0, thresholdRub), 100L);
    }

    @Transactional(readOnly = true)
    public List<SeasonAdjustmentView> list(UUID seasonBudgetId) {
        operations.requireSeasonBudget(seasonBudgetId);
        return adjustments.list(seasonBudgetId).stream().map(this::view).toList();
    }

    @Transactional
    public SeasonAdjustmentView record(UUID seasonBudgetId, SeasonAdjustmentRequest request, String username) {
        SeasonBudget season = requireClosed(seasonBudgetId);
        long amount = signedKopecks(request.amountRub());
        if (amount == 0) throw DomainException.badRequest("SEASON_ADJUSTMENT_ZERO", "Сумма корректировки не может быть нулевой.");
        SeasonAdjustment reversal = request.reversesAdjustmentId() == null ? null : adjustments.requireForUpdate(request.reversesAdjustmentId());
        validateReversal(seasonBudgetId, request, amount, reversal);
        Actor actor = actorIdentity(username);
        long priorExposure = adjustments.governedExposure(seasonBudgetId);
        boolean individuallyLarge = secondApprovalThresholdKopecks == 0 || absolute(amount) >= secondApprovalThresholdKopecks;
        boolean cumulativeLarge = secondApprovalThresholdKopecks == 0
            || saturatedAdd(priorExposure, absolute(amount)) >= secondApprovalThresholdKopecks;
        boolean secondApproval = individuallyLarge || cumulativeLarge;
        if (secondApproval && blankToNull(request.referenceText()) == null) {
            throw DomainException.badRequest("SEASON_ADJUSTMENT_REFERENCE_REQUIRED",
                "Для крупной корректировки укажите номер решения, документа или иное основание.");
        }
        SeasonAdjustment value = new SeasonAdjustment();
        value.setSeasonBudget(season); value.setCategory(request.category()); value.setAmountKopecks(amount);
        value.setReason(request.reason().trim()); value.setPublicExplanation(request.publicExplanation().trim());
        value.setReferenceText(blankToNull(request.referenceText()));
        value.setReversesAdjustment(reversal); value.setCreatedBy(actor.name()); value.setCreatedByUserId(actor.id());
        value.setApprovalScopeExposureKopecks(priorExposure);
        value.setApprovalThresholdKopecks(secondApprovalThresholdKopecks);
        value.setSplitGuardTriggered(cumulativeLarge && !individuallyLarge);
        if (secondApproval) value.setStatus(SeasonAdjustmentStatus.PENDING_APPROVAL);
        else {
            value.setStatus(SeasonAdjustmentStatus.APPROVED); value.setReviewedBy("AUTO_POLICY");
            value.setReviewedAt(time.now()); value.setReviewReason("Сумма ниже порога второго согласования.");
            requireNonNegativeEffective(season, amount);
        }
        adjustments.save(value); adjustments.flush();
        audit.settlement(season.getSettlement(), AuditEventType.SEASON_ADJUSTMENT_RECORDED, actor.name(), "ADMIN",
            "Записана корректировка закрытого сезона " + MoneySupport.kopecksToRubles(amount) + " ₽, статус " + value.getStatus() + ".");
        notifications.queue(season.getSettlement(), "SEASON_ADJUSTMENT_RECORDED", NotificationEventCategory.FINANCE,
            "Для закрытого сезона создана корректировка " + MoneySupport.kopecksToRubles(amount) + " ₽ (" + value.getStatus() + ").");
        return view(value);
    }

    @Transactional
    public SeasonAdjustmentView review(UUID seasonBudgetId, UUID adjustmentId, SeasonAdjustmentReviewRequest request, String username) {
        SeasonBudget season = requireClosed(seasonBudgetId);
        SeasonAdjustment value = adjustments.requireForUpdate(adjustmentId);
        if (!value.getSeasonBudget().getId().equals(seasonBudgetId)) throw DomainException.notFound("SEASON_ADJUSTMENT_NOT_FOUND", "Корректировка сезона не найдена.");
        if (value.getStatus() != SeasonAdjustmentStatus.PENDING_APPROVAL) {
            throw DomainException.conflict("SEASON_ADJUSTMENT_ALREADY_REVIEWED", "Корректировка уже рассмотрена.");
        }
        Actor actor = actorIdentity(username);
        if (sameUser(value.getCreatedByUserId(), value.getCreatedBy(), actor)) {
            throw DomainException.conflict("SEASON_ADJUSTMENT_SELF_APPROVAL_FORBIDDEN",
                "Автор крупной корректировки не может согласовать её самостоятельно.");
        }
        if (request.status() != SeasonAdjustmentStatus.APPROVED && request.status() != SeasonAdjustmentStatus.REJECTED) {
            throw DomainException.badRequest("SEASON_ADJUSTMENT_REVIEW_STATUS", "Выберите APPROVED или REJECTED.");
        }
        if (request.status() == SeasonAdjustmentStatus.APPROVED) requireNonNegativeEffective(season, value.getAmountKopecks());
        value.setStatus(request.status()); value.setReviewedBy(actor.name()); value.setReviewedByUserId(actor.id()); value.setReviewedAt(time.now());
        value.setReviewReason(request.reason().trim()); adjustments.flush();
        AuditEventType auditType = request.status() == SeasonAdjustmentStatus.APPROVED
            ? AuditEventType.SEASON_ADJUSTMENT_APPROVED : AuditEventType.SEASON_ADJUSTMENT_REJECTED;
        audit.settlement(season.getSettlement(), auditType, actor.name(), "ADMIN",
            "Корректировка " + value.getId() + " переведена в " + request.status() + ". Причина: " + value.getReviewReason());
        notifications.queue(season.getSettlement(), auditType.name(), NotificationEventCategory.FINANCE,
            "Корректировка закрытого сезона " + request.status() + ": " + MoneySupport.kopecksToRubles(value.getAmountKopecks()) + " ₽.");
        return view(value);
    }

    private SeasonBudget requireClosed(UUID id) {
        SeasonBudget season = operations.requireSeasonBudgetForUpdate(id);
        if (season.getStatus() != SeasonStatus.CLOSED || season.getCloseSnapshotAt() == null) {
            throw DomainException.conflict("SEASON_ADJUSTMENT_REQUIRES_CLOSED_SEASON",
                "Корректирующая запись разрешена только после закрытия сезона.");
        }
        return season;
    }

    private void validateReversal(UUID seasonId, SeasonAdjustmentRequest request, long amount, SeasonAdjustment reversal) {
        if (reversal == null) return;
        if (!reversal.getSeasonBudget().getId().equals(seasonId)) throw DomainException.badRequest("SEASON_ADJUSTMENT_WRONG_SEASON", "Отменяемая запись относится к другому сезону.");
        if (reversal.getStatus() != SeasonAdjustmentStatus.APPROVED) throw DomainException.conflict("SEASON_ADJUSTMENT_REVERSAL_NOT_APPROVED", "Отменять можно только согласованную корректировку.");
        if (request.category() != reversal.getCategory()) throw DomainException.badRequest("SEASON_ADJUSTMENT_REVERSAL_CATEGORY", "Отменяющая запись должна иметь ту же категорию.");
        if (amount != Math.negateExact(reversal.getAmountKopecks())) throw DomainException.badRequest("SEASON_ADJUSTMENT_REVERSAL_AMOUNT", "Отменяющая запись должна иметь противоположную сумму.");
        if (adjustments.hasReversal(reversal.getId())) throw DomainException.conflict("SEASON_ADJUSTMENT_ALREADY_REVERSED", "Эта корректировка уже отменена или ожидает отмены.");
    }

    private void requireNonNegativeEffective(SeasonBudget season, long delta) {
        long base = season.getCloseTotalOperationSpendKopecks() == null ? 0 : season.getCloseTotalOperationSpendKopecks();
        long effective = Math.addExact(Math.addExact(base, adjustments.approvedTotal(season.getId())), delta);
        if (effective < 0) throw DomainException.badRequest("SEASON_ADJUSTMENT_NEGATIVE_TOTAL", "Корректировка не может сделать итоговый расход отрицательным.");
    }

    private long signedKopecks(BigDecimal amount) {
        if (amount == null) throw DomainException.badRequest("SEASON_ADJUSTMENT_AMOUNT_REQUIRED", "Укажите сумму корректировки.");
        try {
            long value = amount.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
            if (absolute(value) > MAX_ABSOLUTE_KOPECKS) throw new ArithmeticException("too large");
            return value;
        } catch (ArithmeticException exception) {
            throw DomainException.badRequest("SEASON_ADJUSTMENT_AMOUNT_INVALID", "Сумма должна содержать не более двух знаков и быть в допустимом диапазоне.");
        }
    }
    private long absolute(long value) { return value == Long.MIN_VALUE ? Long.MAX_VALUE : Math.abs(value); }
    private SeasonAdjustmentView view(SeasonAdjustment value) {
        return new SeasonAdjustmentView(value.getId(), value.getSeasonBudget().getId(), value.getCategory(),
            MoneySupport.kopecksToRubles(value.getAmountKopecks()), value.getReason(), value.getPublicExplanation(), value.getReferenceText(),
            value.getReversesAdjustment() == null ? null : value.getReversesAdjustment().getId(), value.getStatus(),
            value.getCreatedBy(), value.getCreatedAt(), value.getReviewedBy(), value.getReviewedAt(), value.getReviewReason(),
            MoneySupport.kopecksToRubles(value.getApprovalScopeExposureKopecks()),
            value.getApprovalThresholdKopecks() == null ? null : MoneySupport.kopecksToRubles(value.getApprovalThresholdKopecks()),
            value.isSplitGuardTriggered());
    }
    private Actor actorIdentity(String value) {
        String name = value == null || value.isBlank() ? "system" : value.trim();
        UserAccount user = users.userAccountByUsername(name).orElseThrow(() ->
            DomainException.conflict("SEASON_ADJUSTMENT_ACTOR_IDENTITY_MISSING",
                "Не удалось привязать корректировку к стабильному идентификатору пользователя."));
        return new Actor(user.getId(), user.getUsername());
    }
    private boolean sameUser(UUID storedId, String storedName, Actor actor) {
        if (storedId != null) return storedId.equals(actor.id());
        return storedName != null && storedName.equalsIgnoreCase(actor.name());
    }
    private long saturatedAdd(long left, long right) {
        try { return Math.addExact(left, right); }
        catch (ArithmeticException exception) { return Long.MAX_VALUE; }
    }
    private record Actor(UUID id, String name) {}
    private String blankToNull(String value) { return value == null || value.isBlank() ? null : value.trim(); }
}
