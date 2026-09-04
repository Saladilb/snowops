package com.snowops.service;

import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.ClaimStatus;
import com.snowops.common.DomainEnums.FinancialDisputeStatus;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.common.VersionGuard;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.CostCalculation;
import com.snowops.model.FinancialDispute;
import com.snowops.model.WorkSession;
import com.snowops.web.OperationApiModels.ContractorClaimRequest;
import com.snowops.web.OperationApiModels.FinancialDisputeRequest;
import com.snowops.web.OperationApiModels.FinancialDisputeResolveRequest;
import com.snowops.web.OperationApiModels.FinancialDisputeView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class OperationFinanceService {
    private final OperationsRepository operations;
    private final SnowOpsRepository repository;
    private final WorkResultRepository results;
    private final AuditService audit;
    private final ReportService reports;
    private final CoverageFinalizationService coverageFinalization;
    private final FinancialDecisionService financialDecisions;
    private final OperationLifecycleService lifecycle;
    private final OperationViewMapper views;

    public OperationFinanceService(OperationsRepository operations,
                                   SnowOpsRepository repository,
                                   WorkResultRepository results,
                                   AuditService audit,
                                   ReportService reports,
                                   CoverageFinalizationService coverageFinalization,
                                   FinancialDecisionService financialDecisions,
                                   OperationLifecycleService lifecycle,
                                   OperationViewMapper views) {
        this.operations = operations;
        this.repository = repository;
        this.results = results;
        this.audit = audit;
        this.reports = reports;
        this.coverageFinalization = coverageFinalization;
        this.financialDecisions = financialDecisions;
        this.lifecycle = lifecycle;
        this.views = views;
    }

    @Transactional
    public FinancialDisputeView submitClaim(UUID sessionId, ContractorClaimRequest request, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        CostCalculation cost = requireCost(sessionId);
        requireContractorFinanceWindow(session);
        if (operations.openDispute(sessionId).isPresent()) {
            throw DomainException.conflict("FINANCIAL_DISPUTE_ALREADY_OPEN",
                "Нельзя изменить заявку, пока по выезду открыт финансовый спор.");
        }
        cost.setContractorClaimedAmountKopecks(MoneySupport.rublesToKopecks(request.claimedAmountRub()));
        cost.setContractorClaimedAt(Instant.now());
        cost.setContractorClaimedBy(actor(username));
        cost.setClaimStatus(ClaimStatus.SUBMITTED);
        audit.workSession(session, AuditEventType.CONTRACTOR_CLAIM_SUBMITTED, actor(username), "CONTRACTOR",
            "Подрядчик заявил сумму " + request.claimedAmountRub() + " ₽. "
                + Objects.toString(normalize(request.comment()), ""));
        return views.dispute(operations.openDispute(sessionId).orElse(null), cost);
    }

    @Transactional
    public FinancialDisputeView openDispute(UUID sessionId, FinancialDisputeRequest request, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        CostCalculation cost = requireCost(sessionId);
        requireContractorFinanceWindow(session);
        if (operations.openDispute(sessionId).isPresent()) {
            throw DomainException.conflict("FINANCIAL_DISPUTE_ALREADY_OPEN", "По выезду уже открыт финансовый спор.");
        }
        FinancialDispute dispute = new FinancialDispute();
        dispute.setWorkSession(session);
        dispute.setClaimedAmountKopecks(MoneySupport.rublesToKopecks(request.claimedAmountRub()));
        dispute.setRaisedBy(actor(username));
        dispute.setReason(request.reason().trim());
        operations.save(dispute);
        cost.setContractorClaimedAmountKopecks(dispute.getClaimedAmountKopecks());
        cost.setContractorClaimedAt(Instant.now());
        cost.setContractorClaimedBy(actor(username));
        cost.setClaimStatus(ClaimStatus.DISPUTED);
        audit.workSession(session, AuditEventType.FINANCIAL_DISPUTE_OPENED, actor(username), "CONTRACTOR",
            "Открыт спор на сумму " + request.claimedAmountRub() + " ₽. Причина: " + request.reason().trim());
        return views.dispute(dispute, cost);
    }

    @Transactional(readOnly = true)
    public List<FinancialDisputeView> disputes(UUID sessionId) {
        repository.require(WorkSession.class, sessionId);
        List<FinancialDispute> disputes = operations.disputes(sessionId);
        if (disputes.isEmpty()) return List.of();
        CostCalculation cost = requireCost(sessionId);
        return disputes.stream().map(item -> views.dispute(item, cost)).toList();
    }

    @Transactional
    public FinancialDisputeView resolveDispute(UUID disputeId, FinancialDisputeResolveRequest request, String username) {
        FinancialDispute dispute = operations.requireDisputeForUpdate(disputeId);
        VersionGuard.require(request.expectedVersion(), dispute.getVersion(), "финансовый спор");
        boolean awaitingSecond = dispute.getStatus() == FinancialDisputeStatus.PENDING_SECOND_APPROVAL;
        if (dispute.getStatus() != FinancialDisputeStatus.OPEN && !awaitingSecond) {
            throw DomainException.conflict("FINANCIAL_DISPUTE_ALREADY_RESOLVED", "Финансовый спор уже закрыт.");
        }
        if (request.status() == FinancialDisputeStatus.OPEN
            || request.status() == FinancialDisputeStatus.PENDING_SECOND_APPROVAL) {
            throw DomainException.badRequest("FINANCIAL_DISPUTE_STATUS_INVALID", "Для закрытия выберите итоговый статус.");
        }
        WorkSession session = repository.requireWorkSessionForUpdate(dispute.getWorkSession().getId());
        SeasonRules.requireMutable(session);
        if (session.getStatus() == WorkSessionStatus.PUBLISHED) {
            throw DomainException.conflict("PUBLISHED_FINANCE_IMMUTABLE",
                "Опубликованную сумму нельзя менять спором; создайте исправляющую версию отчёта.");
        }
        CostCalculation cost = requireCost(session.getId());
        operations.requireOperationForUpdate(session.getOperation().getId());
        long priorExposure = operations.financialAdjustmentExposure(session.getOperation().getId(), cost.getId());
        String currentActor = actor(username);
        String resolution = normalize(request.resolution());
        if (awaitingSecond && resolution == null) resolution = normalize(dispute.getResolution());

        if (request.status() == FinancialDisputeStatus.REJECTED
            || request.status() == FinancialDisputeStatus.CANCELLED) {
            if (resolution == null) {
                throw DomainException.badRequest("DISPUTE_RESOLUTION_REQUIRED",
                    "Для отклонения или отмены финансового спора укажите причину.");
            }
            dispute.setStatus(request.status());
            dispute.setResolution(resolution);
            dispute.setResolvedAmountKopecks(null);
            dispute.setResolvedBy(currentActor);
            dispute.setResolvedAt(Instant.now());
            cost.setClaimStatus(request.status() == FinancialDisputeStatus.REJECTED
                ? ClaimStatus.REJECTED : ClaimStatus.SUBMITTED);
            financialDecisions.clearPending(cost);
            reports.generateDrafts(session);
            lifecycle.synchronize(session);
            audit.workSession(session, AuditEventType.FINANCIAL_DISPUTE_RESOLVED,
                currentActor, "ADMIN", "Финансовый спор закрыт: " + request.status() + ". " + resolution);
            operations.flush();
            return views.dispute(dispute, cost);
        }

        if (request.resolvedAmountRub() == null) {
            throw DomainException.badRequest("RESOLVED_AMOUNT_REQUIRED",
                "Для принятого или урегулированного спора укажите итоговую сумму.");
        }
        coverageFinalization.synchronizeForFinancialDecision(session);
        long approved = MoneySupport.rublesToKopecks(request.resolvedAmountRub());
        long calculated = cost.getCalculatedAmountKopecks();
        ApprovalStatus approvalStatus = approved == calculated ? ApprovalStatus.APPROVED : ApprovalStatus.ADJUSTED;
        FinancialDecisionService.Decision decision = financialDecisions.validate(
            approvalStatus, approved, calculated, resolution, priorExposure);

        if (awaitingSecond && (!Objects.equals(dispute.getResolvedAmountKopecks(), approved)
            || !Objects.equals(normalize(dispute.getResolution()), decision.reason())
            || !Objects.equals(cost.getApprovalBasisCalculatedKopecks(), calculated))) {
            throw DomainException.conflict("SECOND_APPROVAL_DECISION_CHANGED",
                "Второй согласующий должен подтвердить ту же сумму, причину и расчётную базу.");
        }

        FinancialDecisionService.Result applyResult = financialDecisions.apply(cost, decision, currentActor);
        if (applyResult == FinancialDecisionService.Result.PENDING_SECOND) {
            cost.setClaimStatus(ClaimStatus.DISPUTED);
            dispute.setStatus(FinancialDisputeStatus.PENDING_SECOND_APPROVAL);
            dispute.setResolution(decision.reason());
            dispute.setResolvedAmountKopecks(approved);
            operations.flush();
            reports.generateDrafts(session);
            lifecycle.synchronize(session);
            audit.workSession(session, AuditEventType.FINANCIAL_DISPUTE_RESOLVED, currentActor, "ADMIN",
                "Решение по крупной корректировке ожидает второго подтверждения. Дельта: "
                    + MoneySupport.kopecksToRubles(decision.deltaKopecks())
                    + " ₽. Выезд остаётся завершённым до отдельной административной проверки и закрытия водительской догрузки.");
            operations.flush();
            return views.dispute(dispute, cost);
        }

        cost.setClaimStatus(ClaimStatus.ACCEPTED);
        dispute.setStatus(request.status());
        dispute.setResolution(decision.reason());
        dispute.setResolvedAmountKopecks(approved);
        dispute.setResolvedBy(currentActor);
        dispute.setResolvedAt(Instant.now());
        operations.flush();
        reports.generateDrafts(session);
        lifecycle.synchronize(session);
        audit.workSession(session, AuditEventType.FINANCIAL_DISPUTE_RESOLVED,
            currentActor, "ADMIN", "Финансовый спор закрыт: " + request.status()
                + ", итоговая сумма " + request.resolvedAmountRub() + " ₽. "
                + (decision.reason() == null ? "" : decision.reason()));
        operations.flush();
        return views.dispute(dispute, cost);
    }

    private void requireContractorFinanceWindow(WorkSession session) {
        if (session.getStatus() != WorkSessionStatus.COMPLETED) {
            throw DomainException.conflict("CONTRACTOR_FINANCE_WINDOW_CLOSED",
                "Заявку или спор можно изменить только после завершения выезда и до окончательной административной проверки.");
        }
    }

    private CostCalculation requireCost(UUID sessionId) {
        return results.cost(sessionId).orElseThrow(() ->
            DomainException.conflict("COST_NOT_CALCULATED", "Расчёт стоимости ещё не сформирован."));
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "system" : username.trim();
    }

    private String normalize(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }
}
