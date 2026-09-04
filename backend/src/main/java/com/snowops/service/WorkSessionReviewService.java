package com.snowops.service;

import com.snowops.common.VersionGuard;
import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.ClaimStatus;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.OperationsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.model.CostCalculation;
import com.snowops.model.SegmentCoverage;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.CoverageOverrideRequest;
import com.snowops.web.ApiModels.CoverageView;
import com.snowops.web.ApiModels.SessionReviewRequest;
import com.snowops.web.ApiModels.WorkSessionView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/** Owns human review, manual correction and immutable publication of work results. */
@Service
public class WorkSessionReviewService {
    private final SnowOpsRepository repository;
    private final WorkResultRepository resultRepository;
    private final OperationsRepository operationsRepository;
    private final ApiMapper mapper;
    private final CoverageService coverageService;
    private final CoverageFinalizationService coverageFinalizationService;
    private final TrackingRepository trackingRepository;
    private final ReportService reportService;
    private final AuditService auditService;
    private final WorkSessionStateMachine stateMachine;
    private final DriverLinkService driverLinkService;
    private final DriverWebSessionService driverWebSessionService;
    private final FinancialDecisionService financialDecisionService;
    private final OperationLifecycleService operationLifecycleService;
    private final DriverInputPolicyService driverInputPolicy;
    private final ResidentIssueLifecycleService residentIssueLifecycle;

    @Autowired
    public WorkSessionReviewService(SnowOpsRepository repository,
                                    WorkResultRepository resultRepository,
                                    OperationsRepository operationsRepository,
                                    ApiMapper mapper,
                                    CoverageService coverageService,
                                    CoverageFinalizationService coverageFinalizationService,
                                    TrackingRepository trackingRepository,
                                    ReportService reportService,
                                    AuditService auditService,
                                    WorkSessionStateMachine stateMachine,
                                    DriverLinkService driverLinkService,
                                    DriverWebSessionService driverWebSessionService,
                                    FinancialDecisionService financialDecisionService,
                                    OperationLifecycleService operationLifecycleService,
                                    DriverInputPolicyService driverInputPolicy,
                                    ResidentIssueLifecycleService residentIssueLifecycle) {
        this.repository = repository;
        this.resultRepository = resultRepository;
        this.operationsRepository = operationsRepository;
        this.mapper = mapper;
        this.coverageService = coverageService;
        this.coverageFinalizationService = coverageFinalizationService;
        this.trackingRepository = trackingRepository;
        this.reportService = reportService;
        this.auditService = auditService;
        this.stateMachine = stateMachine;
        this.driverLinkService = driverLinkService;
        this.driverWebSessionService = driverWebSessionService;
        this.financialDecisionService = financialDecisionService;
        this.operationLifecycleService = operationLifecycleService;
        this.driverInputPolicy = driverInputPolicy;
        this.residentIssueLifecycle = residentIssueLifecycle;
    }

    WorkSessionReviewService(SnowOpsRepository repository,
                             WorkResultRepository resultRepository,
                             OperationsRepository operationsRepository,
                             ApiMapper mapper,
                             CoverageService coverageService,
                             CoverageFinalizationService coverageFinalizationService,
                             TrackingRepository trackingRepository,
                             ReportService reportService,
                             AuditService auditService,
                             WorkSessionStateMachine stateMachine,
                             DriverLinkService driverLinkService,
                             DriverWebSessionService driverWebSessionService,
                             FinancialDecisionService financialDecisionService,
                             OperationLifecycleService operationLifecycleService) {
        this(repository, resultRepository, operationsRepository, mapper, coverageService, coverageFinalizationService,
            trackingRepository, reportService, auditService, stateMachine, driverLinkService, driverWebSessionService,
            financialDecisionService, operationLifecycleService, new DriverInputPolicyService(),
            ResidentIssueLifecycleService.noop());
    }

    @Transactional
    public WorkSessionView review(UUID id, SessionReviewRequest request, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(id);
        SeasonRules.requireMutable(session);
        VersionGuard.require(request.expectedVersion(), session.getVersion(), "выезд");
        stateMachine.requireStatus(session, "проверить расчёт", WorkSessionStatus.COMPLETED, WorkSessionStatus.REVIEWED);
        if (operationsRepository.openDispute(id).isPresent()) {
            throw DomainException.conflict("OPEN_FINANCIAL_DISPUTE",
                "Нельзя завершить проверку, пока финансовый спор не урегулирован или не отклонён.");
        }
        if (session.getStatus() == WorkSessionStatus.COMPLETED) {
            var closure = driverInputPolicy.closeForReview(session,
                Boolean.TRUE.equals(request.forceCloseDriverInput()), request.driverInputCloseReason(), actor(username));
            if (closure.changed()) {
                auditService.workSession(session, AuditEventType.DRIVER_INPUT_CLOSED, actor(username), "ADMIN",
                    "Водительский ввод закрыт перед проверкой. Основание: " + closure.reason()
                        + ". Осталось локально по последнему отчёту телефона: GPS=" + session.getDriverPendingGpsCount()
                        + ", media=" + session.getDriverPendingMediaCount() + ".");
            }
        }
        coverageFinalizationService.synchronizeForFinancialDecision(session);
        session.setAdminComment(request.adminComment());
        session.setPublicComment(request.publicComment());
        CostCalculation cost = resultRepository.cost(id).orElseThrow(() ->
            DomainException.conflict("COST_NOT_CALCULATED", "Расчёт стоимости для выезда ещё не сформирован."));
        operationsRepository.requireOperationForUpdate(session.getOperation().getId());
        long priorExposure = operationsRepository.financialAdjustmentExposure(session.getOperation().getId(), cost.getId());
        ApprovalStatus approvalStatus = request.approvalStatus() == null
            ? ApprovalStatus.PENDING_REVIEW : request.approvalStatus();
        Long requestedClaimKopecks = request.contractorClaimedAmountRub() == null
            ? cost.getContractorClaimedAmountKopecks()
            : MoneySupport.rublesToKopecks(request.contractorClaimedAmountRub());
        if (session.getStatus() == WorkSessionStatus.REVIEWED
            && request.contractorClaimedAmountRub() != null
            && !java.util.Objects.equals(cost.getContractorClaimedAmountKopecks(), requestedClaimKopecks)) {
            throw DomainException.conflict("CONTRACTOR_CLAIM_IMMUTABLE_AFTER_REVIEW",
                "После начала административной проверки заявленную подрядчиком сумму менять нельзя.");
        }
        cost.setContractorClaimedAmountKopecks(requestedClaimKopecks);
        Long approvedKopecks = approvalStatus == ApprovalStatus.REJECTED || request.approvedAmountRub() == null
            ? null : MoneySupport.rublesToKopecks(request.approvedAmountRub());
        FinancialDecisionService.Decision decision = financialDecisionService.validate(
            approvalStatus, approvedKopecks, cost.getCalculatedAmountKopecks(), request.adjustmentReason(), priorExposure);
        FinancialDecisionService.Result result = financialDecisionService.apply(cost, decision, actor(username));

        if (result == FinancialDecisionService.Result.PENDING_SECOND) {
            if (session.getStatus() == WorkSessionStatus.COMPLETED) {
                stateMachine.transition(session, WorkSessionStatus.REVIEWED, "зафиксировать крупную корректировку");
            }
            driverLinkService.revoke(session, Instant.now());
            driverWebSessionService.revokeForWorkSession(session.getId());
            reportService.generateDrafts(session);
            operationLifecycleService.synchronize(session);
            auditService.workSession(session, AuditEventType.SESSION_REVIEWED, actor(username), "ADMIN",
                "Крупная финансовая корректировка зафиксирована и ожидает второго подтверждения. Дельта: "
                    + MoneySupport.kopecksToRubles(decision.deltaKopecks())
                    + " ₽. Водительский доступ отозван до завершения проверки.");
            repository.flush();
            return mapper.workSession(session, true, true);
        }

        if (cost.getContractorClaimedAmountKopecks() != null) {
            cost.setClaimStatus(approvalStatus == ApprovalStatus.REJECTED ? ClaimStatus.REJECTED : ClaimStatus.ACCEPTED);
        }
        if (session.getStatus() == WorkSessionStatus.COMPLETED) {
            stateMachine.transition(session, WorkSessionStatus.REVIEWED, "проверить расчёт");
        }
        driverLinkService.revoke(session, Instant.now());
        driverWebSessionService.revokeForWorkSession(session.getId());
        reportService.generateDrafts(session);
        operationLifecycleService.synchronize(session);
        auditService.workSession(session, AuditEventType.SESSION_REVIEWED, actor(username), "ADMIN",
            "Расчёт проверен ответственным. Статус: " + approvalStatus
                + (cost.getAdjustmentReason() == null ? "" : ". Причина корректировки: " + cost.getAdjustmentReason()));
        repository.flush();
        return mapper.workSession(session, true, true);
    }

    @Transactional
    public WorkSessionView publish(UUID id, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(id);
        SeasonRules.requireMutable(session);
        stateMachine.requireStatus(session, "опубликовать отчёт", WorkSessionStatus.REVIEWED);
        if (operationsRepository.openDispute(id).isPresent()) {
            throw DomainException.conflict("OPEN_FINANCIAL_DISPUTE",
                "Нельзя публиковать отчёт, пока финансовый спор не закрыт.");
        }
        if (operationsRepository.unresolvedCorrectiveChildCount(id) > 0) {
            throw DomainException.conflict("CORRECTIVE_SESSION_UNRESOLVED",
                "Нельзя публиковать исходный отчёт, пока связанный корректирующий выезд не опубликован или не отменён.");
        }
        if (trackingRepository.coverageRecalculationState(id).pending()) {
            throw DomainException.conflict("COVERAGE_RECALCULATION_PENDING",
                "Нельзя публиковать отчёт: после проверки появились необработанные GPS-данные. Повторно выполните административную проверку.");
        }
        CostCalculation cost = resultRepository.cost(id).orElseThrow(() ->
            DomainException.conflict("COST_NOT_CALCULATED", "Расчёт стоимости для выезда ещё не сформирован."));
        if (cost.getApprovalStatus() != ApprovalStatus.APPROVED
            && cost.getApprovalStatus() != ApprovalStatus.ADJUSTED) {
            throw DomainException.conflict("COST_NOT_APPROVED",
                "Нельзя публиковать отклонённый или не проверенный расчёт.");
        }
        if (cost.isSecondApprovalRequired() && cost.getSecondApprovedAt() == null) {
            throw DomainException.conflict("SECOND_APPROVAL_REQUIRED",
                "Крупная корректировка суммы должна быть подтверждена вторым ответственным пользователем.");
        }
        if (!financialDecisionService.isBoundToCurrentCalculation(cost)) {
            throw DomainException.conflict("FINANCIAL_DECISION_STALE",
                "Финансовое решение относится к другой расчётной базе. Выполните проверку заново.");
        }
        if (cost.getApprovedAmountKopecks() == null) {
            throw DomainException.conflict("APPROVED_AMOUNT_REQUIRED",
                "Перед публикацией необходимо утвердить итоговую сумму.");
        }
        driverLinkService.revoke(session, java.time.Instant.now());
        driverWebSessionService.revokeForWorkSession(session.getId());
        stateMachine.transition(session, WorkSessionStatus.PUBLISHED, "опубликовать отчёт");
        reportService.publish(session, actor(username));
        residentIssueLifecycle.onPublished(session);
        operationLifecycleService.synchronize(session);
        auditService.workSession(session, AuditEventType.SESSION_PUBLISHED, actor(username), "ADMIN",
            "Опубликован неизменяемый отчёт для жителей с контрольной суммой снимка.");
        auditService.workSession(session, AuditEventType.REPORT_SNAPSHOT_PUBLISHED, actor(username), "ADMIN",
            "Зафиксированы снимки публичного, административного и подрядного отчётов.");
        repository.flush();
        return mapper.workSession(session, true, true);
    }

    @Transactional
    public CoverageView overrideCoverage(UUID sessionId, UUID roadId, CoverageOverrideRequest request, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        stateMachine.requireStatus(session, "скорректировать покрытие", WorkSessionStatus.COMPLETED);
        coverageFinalizationService.synchronize(session);
        if (request.notes() == null || request.notes().isBlank()) {
            throw DomainException.badRequest("COVERAGE_OVERRIDE_REASON_REQUIRED",
                "Для ручной корректировки участка укажите причину.");
        }
        SegmentCoverage previous = resultRepository.coverage(sessionId, roadId).orElseThrow(() ->
            DomainException.notFound("COVERAGE_NOT_FOUND", "Расчёт покрытия для участка не найден."));
        VersionGuard.require(request.expectedVersion(), previous.getVersion(), "покрытие участка");
        String previousState = "до корректировки: статус=" + previous.getCoverageStatus()
            + ", покрытие=" + previous.getCoveragePercent() + "%"
                + ", confidence=" + previous.getEvidenceScore();
        SegmentCoverage coverage = coverageService.override(sessionId, roadId, request.status(), request.notes().trim(), actor(username));
        reportService.generateDrafts(session);
        auditService.workSession(session, AuditEventType.COVERAGE_OVERRIDDEN, actor(username), "ADMIN",
            "Участок " + coverage.getRoadSegment().getName() + " вручную установлен в статус " + request.status()
                + ". " + previousState + ". Причина: " + request.notes().trim());
        repository.flush();
        return mapper.coverage(coverage);
    }



    private String actor(String username) {
        return username == null || username.isBlank() ? "admin" : username;
    }
}
