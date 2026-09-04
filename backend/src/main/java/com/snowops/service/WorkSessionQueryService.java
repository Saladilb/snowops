package com.snowops.service;

import com.snowops.common.DomainException;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.common.DomainEnums.ContractorFinancialStatus;
import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.ClaimStatus;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.UserAccessRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.ContractorSessionView;
import com.snowops.web.ApiModels.DriverSessionView;
import com.snowops.web.ApiModels.DriverHeartbeatView;
import com.snowops.web.ApiModels.ReportView;
import com.snowops.web.ApiModels.WorkSessionView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class WorkSessionQueryService {
    private static final String DRIVER_CONSENT_TEXT = "Я понимаю, что во время этого выезда SnowOps фиксирует геолокацию только для подтверждения выполнения работ по уборке/контрольному проезду. Данные используются для отчёта посёлка, расчёта времени и истории работ; круглосуточная слежка не ведётся.";

    private final SnowOpsRepository repository;
    private final UserAccessRepository accessRepository;
    private final TrackingRepository trackingRepository;
    private final WorkResultRepository resultRepository;
    private final ApiMapper mapper;
    private final long defaultMediaRetentionHours;
    private final SensitiveDataCipher sensitiveDataCipher;

    public WorkSessionQueryService(SnowOpsRepository repository,
                                   UserAccessRepository accessRepository,
                                   TrackingRepository trackingRepository,
                                   WorkResultRepository resultRepository,
                                   ApiMapper mapper, SensitiveDataCipher sensitiveDataCipher,
                                   @Value("${snowops.media.retention-hours}") long defaultMediaRetentionHours) {
        this.repository = repository;
        this.accessRepository = accessRepository;
        this.trackingRepository = trackingRepository;
        this.resultRepository = resultRepository;
        this.mapper = mapper;
        this.sensitiveDataCipher = sensitiveDataCipher;
        this.defaultMediaRetentionHours = defaultMediaRetentionHours;
    }

    @Transactional(readOnly = true)
    public List<WorkSessionView> list(UUID settlementId) {
        return list(settlementId, 200);
    }

    @Transactional(readOnly = true)
    public List<WorkSessionView> list(UUID settlementId, int limit) {
        repository.require(Settlement.class, settlementId);
        return repository.workSessions(settlementId, limit).stream().map(item -> mapper.workSession(item, false, false)).toList();
    }

    @Transactional(readOnly = true)
    public WorkSessionView get(UUID id, boolean includeDriverCredential) {
        return mapper.workSession(repository.require(WorkSession.class, id), true, includeDriverCredential);
    }

    @Transactional(readOnly = true)
    public ReportView report(UUID sessionId, ReportType type) {
        repository.require(WorkSession.class, sessionId);
        return resultRepository.report(sessionId, type).map(mapper::report)
            .orElseThrow(() -> DomainException.notFound("REPORT_NOT_FOUND", "Отчёт не найден."));
    }

    @Transactional(readOnly = true)
    public List<ReportView> reportHistory(UUID sessionId) {
        return reportHistory(sessionId, 100);
    }

    @Transactional(readOnly = true)
    public List<ReportView> reportHistory(UUID sessionId, int limit) {
        repository.require(WorkSession.class, sessionId);
        return resultRepository.reportHistory(sessionId, limit).stream().map(mapper::report).toList();
    }

    @Transactional(readOnly = true)
    public List<ContractorSessionView> contractorSessions(String username) {
        return accessRepository.contractorSessions(username).stream().map(this::contractorView).toList();
    }

    @Transactional(readOnly = true)
    public ContractorSessionView contractorSession(UUID id) {
        return contractorView(repository.require(WorkSession.class, id));
    }

    @Transactional(readOnly = true)
    public DriverSessionView driverView(UUID sessionId) {
        return driverView(repository.require(WorkSession.class, sessionId));
    }

    @Transactional(readOnly = true)
    public DriverHeartbeatView driverHeartbeat(UUID sessionId) {
        WorkSession session = repository.require(WorkSession.class, sessionId);
        return new DriverHeartbeatView(session.getStatus(), session.getGpsHealthStatus(),
            session.getLastGpsReceivedAt(), session.getEndedAt());
    }

    public DriverSessionView driverView(WorkSession session) {
        return new DriverSessionView(
            session.getId(), session.getSettlement().getName(), session.getSettlement().getTimezone(), session.getSessionMode(), session.getReason(),
            frozen(session.getCleaningPlanNameSnapshot(), session.getCleaningPlan() == null ? null : session.getCleaningPlan().getName()),
            frozen(session.getVehicleNameSnapshot(), session.getVehicle() == null ? null : session.getVehicle().getName()), session.getStatus(),
            session.getStartedAt(), session.getEndedAt(), session.getDriverInputDeadlineAt(), session.getDriverSyncReportedAt(),
            session.getDriverSyncConfirmedAt(), session.getDriverInputClosedAt(), session.getDriverInputCloseReason(),
            session.getDriverPendingGpsCount(), session.getDriverPendingMediaCount(), session.getDriverLastLocalGpsAt(),
            session.getPlannedComment(),
            trackingRepository.gpsPointCount(session.getId()), session.getGpsHealthStatus(), session.getLastGpsReceivedAt(),
            resultRepository.evidenceCount(session.getId()),
            session.isMediaCaptureEnabled(), session.getPhotoIntervalSeconds(), session.isVideoCaptureEnabled(),
            session.getVideoClipSeconds(), session.getVideoIntervalSeconds(),
            session.isMediaCaptureEnabled()
                ? "Камера направлена наружу, звук не записывается. Кадры удаляются автоматически через " + mediaRetentionHours(session) + " ч."
                : "Автофото и видео выключены для этого выезда.",
            session.getSessionMode() == com.snowops.common.DomainEnums.WorkSessionMode.TEST
                ? "Геолокация фиксируется только во время тестового проезда."
                : "Геолокация фиксируется только во время выполнения выезда по уборке дорог.",
            session.getDriverTokenExpiresAt(), session.getDriverConsentAcceptedAt(), session.getDriverConsentName(),
            session.getDriverConsentTextVersion(), DRIVER_CONSENT_TEXT, recoverySigningSecret(session));
    }

    private ContractorSessionView contractorView(WorkSession session) {
        var costEntity = resultRepository.cost(session.getId()).orElse(null);
        var cost = costEntity == null ? null : mapper.cost(costEntity);
        var coverage = resultRepository.coverages(session.getId()).stream().map(mapper::coverage).toList();
        var reports = resultRepository.report(session.getId(), ReportType.CONTRACTOR).map(mapper::report).stream().toList();
        boolean published = session.getStatus() == WorkSessionStatus.PUBLISHED;
        return new ContractorSessionView(session.getId(), session.getSettlement().getId(), session.getSettlement().getName(),
            session.getOperation() == null ? null : session.getOperation().getId(),
            session.getOperation() == null ? null : session.getOperation().getReason(),
            session.getSessionMode(), session.getReason(),
            frozen(session.getVehicleNameSnapshot(), session.getVehicle() == null ? null : session.getVehicle().getName()),
            session.getStatus(), contractorFinancialStatus(costEntity), published,
            session.getStartedAt(), session.getEndedAt(), cost, coverage, reports);
    }

    private ContractorFinancialStatus contractorFinancialStatus(com.snowops.model.CostCalculation cost) {
        if (cost == null) return ContractorFinancialStatus.NOT_SUBMITTED;
        if (cost.getApprovalStatus() == ApprovalStatus.REJECTED || cost.getClaimStatus() == ClaimStatus.REJECTED) {
            return ContractorFinancialStatus.REJECTED;
        }
        if ((cost.getApprovalStatus() == ApprovalStatus.APPROVED
            || cost.getApprovalStatus() == ApprovalStatus.ADJUSTED)
            && cost.getApprovedAmountKopecks() != null
            && (!cost.isSecondApprovalRequired() || cost.getSecondApprovedAt() != null)) {
            return ContractorFinancialStatus.APPROVED;
        }
        boolean claimSubmitted = cost.getClaimStatus() == ClaimStatus.SUBMITTED
            || cost.getClaimStatus() == ClaimStatus.DISPUTED
            || cost.getContractorClaimedAmountKopecks() != null;
        if (!claimSubmitted) return ContractorFinancialStatus.NOT_SUBMITTED;
        if (cost.getApprovalStatus() == ApprovalStatus.PENDING_REVIEW) {
            return ContractorFinancialStatus.UNDER_REVIEW;
        }
        return ContractorFinancialStatus.CLAIM_SUBMITTED;
    }

    private String frozen(String snapshot, String fallback) {
        return snapshot != null ? snapshot : fallback;
    }

    private String recoverySigningSecret(WorkSession session) {
        return session.getRecoverySigningSecretCiphertext() == null ? null
            : sensitiveDataCipher.decryptString(session.getRecoverySigningSecretCiphertext());
    }

    private long mediaRetentionHours(WorkSession session) {
        int configured = session.getSettlement() == null ? 0 : session.getSettlement().getEvidenceRetentionHours();
        return configured > 0 ? configured : defaultMediaRetentionHours;
    }
}
