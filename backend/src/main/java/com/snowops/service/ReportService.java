package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.CoverageStatus;
import com.snowops.common.DomainEnums.ReportStatus;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.common.DomainEnums.RoadPriority;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.OperationsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.CostCalculation;
import com.snowops.model.Report;
import com.snowops.model.ReportSnapshotDocument;
import com.snowops.model.SegmentCoverage;
import com.snowops.model.WorkSession;
import com.snowops.model.WorkSessionRoadScope;
import com.snowops.web.ApiModels.ReportCorrectionRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Optional;
import java.util.Locale;
import java.util.UUID;

@Service
public class ReportService {
    private final SnowOpsRepository repository;
    private final WorkResultRepository resultRepository;
    private final OperationsRepository operationsRepository;
    private final ReportSnapshotService snapshotService;
    private final AuditService auditService;
    private final SeasonAggregateService seasonAggregates;
    private final NotificationService notifications;
    private final OperationLifecycleService operationLifecycleService;
    private final PublicReportAccessPolicy publicReportAccessPolicy;

    public ReportService(SnowOpsRepository repository,
                         WorkResultRepository resultRepository,
                         OperationsRepository operationsRepository,
                         ReportSnapshotService snapshotService,
                         AuditService auditService,
                         SeasonAggregateService seasonAggregates,
                         NotificationService notifications,
                         OperationLifecycleService operationLifecycleService,
                         PublicReportAccessPolicy publicReportAccessPolicy) {
        this.repository = repository;
        this.resultRepository = resultRepository;
        this.operationsRepository = operationsRepository;
        this.snapshotService = snapshotService;
        this.auditService = auditService;
        this.seasonAggregates = seasonAggregates;
        this.notifications = notifications;
        this.operationLifecycleService = operationLifecycleService;
        this.publicReportAccessPolicy = publicReportAccessPolicy;
    }

    @Transactional
    public void generateDrafts(WorkSession session) {
        List<SegmentCoverage> coverage = resultRepository.coverages(session.getId());
        List<WorkSessionRoadScope> frozenScope = operationsRepository.roadScope(session.getId());
        CostCalculation cost = resultRepository.cost(session.getId()).orElse(null);
        upsert(session, ReportType.ADMIN, ReportStatus.DRAFT, adminSummary(session, frozenScope, coverage, cost), null, null);
        upsert(session, ReportType.PUBLIC, ReportStatus.DRAFT, publicSummary(session, frozenScope, coverage, cost), null, null);
        upsert(session, ReportType.CONTRACTOR, ReportStatus.DRAFT, contractorSummary(session, frozenScope, cost), null, null);
    }

    @Transactional
    public Report publish(WorkSession session, String publishedBy) {
        List<SegmentCoverage> coverage = resultRepository.coverages(session.getId());
        CostCalculation cost = resultRepository.cost(session.getId()).orElse(null);
        boolean publicSessionAllowed = publicReportAccessPolicy.allowsPublicSessionUrl(session);
        String publicUrl = publicSessionAllowed
            ? "/p/" + session.getSettlement().getPublicSlug() + "/session/" + session.getId()
            : null;
        Instant publishedAt = Instant.now();
        var frozenScope = operationsRepository.roadScope(session.getId());
        var snapshot = snapshotService.capture(session, frozenScope, coverage, cost,
            resultRepository.publicEvidenceForSnapshot(session.getId()), publishedAt, publishedBy);
        ReportSnapshotDocument document = snapshotService.createDocument(session, snapshot, 1, null, null);
        Report admin = upsert(session, ReportType.ADMIN, ReportStatus.PUBLISHED,
            adminSummary(session, frozenScope, coverage, cost), null, publishedAt);
        admin.setRevision(1);
        snapshotService.attach(admin, document);
        Report contractor = upsert(session, ReportType.CONTRACTOR, ReportStatus.PUBLISHED,
            contractorSummary(session, frozenScope, cost), null, publishedAt);
        contractor.setRevision(1);
        snapshotService.attach(contractor, document);
        Report publicReport = upsert(session, ReportType.PUBLIC, ReportStatus.PUBLISHED,
            publicSummary(session, frozenScope, coverage, cost), publicUrl, publishedAt);
        publicReport.setRevision(1);
        snapshotService.attach(publicReport, document);
        repository.flush();
        seasonAggregates.recalculateCurrent(session.getSettlement().getId());
        boolean pilot = session.getSessionMode() == com.snowops.common.DomainEnums.WorkSessionMode.TEST;
        if (publicSessionAllowed) {
            String shareText = (pilot ? "Пробный выезд SnowOps" : "Уборка") + " в «"
                + session.getSettlement().getName() + (pilot ? "» завершён. " : "» завершена. ")
                + "Открыть карту и проверенный результат:";
            notifications.queue(session, "REPORT_PUBLISHED",
                (pilot ? "Пробный результат опубликован" : "Результат опубликован") + " — "
                    + session.getSettlement().getName() + "\n\n"
                    + "Карта и подтверждённые данные уже доступны жителям. Можно открыть отчёт или сразу отправить его в чат.",
                List.of(
                    notifications.publicAction("Открыть отчёт", session),
                    notifications.sharePublicAction("Отправить жителям", session, shareText)
                ));
        } else {
            notifications.queue(session, "REPORT_PUBLISHED",
                "Тестовый результат сохранён — " + session.getSettlement().getName() + "\n\n"
                    + "Этот TEST-выезд не опубликован жителям. Откройте административный результат для проверки.",
                List.of(notifications.adminAction("Открыть результат", session)));
        }
        return publicReport;
    }

    @Transactional(readOnly = true)
    public Optional<PublishedReportSnapshot> publishedSnapshot(java.util.UUID sessionId, ReportType type) {
        return resultRepository.report(sessionId, type).flatMap(snapshotService::read);
    }

    @Transactional(readOnly = true)
    public Optional<String> publishedReportHash(java.util.UUID sessionId, ReportType type) {
        return resultRepository.report(sessionId, type).map(report -> report.getReportSnapshot() == null
            ? report.getSnapshotSha256() : report.getReportSnapshot().getSnapshotSha256())
            .filter(value -> value != null && !value.isBlank());
    }

    @Transactional
    public Report correct(UUID sessionId, ReportCorrectionRequest request, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        if (session.getStatus() != com.snowops.common.DomainEnums.WorkSessionStatus.PUBLISHED) {
            throw DomainException.conflict("REPORT_CORRECTION_REQUIRES_PUBLISHED",
                "Исправляющая версия создаётся только для опубликованного выезда.");
        }
        Report currentPublic = resultRepository.report(sessionId, ReportType.PUBLIC).orElseThrow(() ->
            DomainException.notFound("PUBLISHED_REPORT_NOT_FOUND", "Текущий опубликованный отчёт не найден."));
        ReportSnapshotDocument previousDocument = currentPublic.getReportSnapshot();
        PublishedReportSnapshot previous = snapshotService.read(currentPublic).orElseThrow(() ->
            DomainException.conflict("PUBLISHED_SNAPSHOT_NOT_FOUND", "У опубликованного отчёта отсутствует снимок."));
        PublishedReportSnapshot corrected = correctedSnapshot(previous, request, username,
            resultRepository.publicEvidenceForSnapshot(sessionId));
        int revision = currentPublic.getRevision() + 1;
        ReportSnapshotDocument document = snapshotService.createDocument(session, corrected, revision, previousDocument, request.reason().trim());
        Report publicReport = null;
        java.util.Map<ReportType, Report> previousReports = new java.util.EnumMap<>(ReportType.class);
        java.util.Map<ReportType, Report> replacements = new java.util.EnumMap<>(ReportType.class);
        for (ReportType type : ReportType.values()) {
            Report old = resultRepository.report(sessionId, type).orElseThrow(() ->
                DomainException.notFound("PUBLISHED_REPORT_NOT_FOUND", "Не найден текущий отчёт типа " + type));
            previousReports.put(type, old);
            old.setStatus(ReportStatus.REPLACED);
            old.setCorrectionReason(request.reason().trim());
        }
        // Free the partial unique slot for the current PUBLISHED revision before
        // inserting the replacement rows. V30 validates the back-reference at commit.
        repository.flush();
        for (ReportType type : ReportType.values()) {
            Report old = previousReports.get(type);
            Report replacement = new Report();
            replacement.setWorkSession(session);
            replacement.setType(type);
            replacement.setStatus(ReportStatus.PUBLISHED);
            replacement.setRevision(revision);
            replacement.setSupersedesReport(old);
            replacement.setCorrectionReason(request.reason().trim());
            replacement.setTitle(old.getTitle());
            replacement.setSummary(correctedSummary(type, corrected, revision, request.reason().trim()));
            replacement.setPublicUrl(old.getPublicUrl());
            replacement.setGeneratedAt(Instant.now());
            replacement.setPublishedAt(corrected.publishedAt());
            snapshotService.attach(replacement, document);
            repository.save(replacement);
            replacements.put(type, replacement);
            if (type == ReportType.PUBLIC) publicReport = replacement;
        }
        repository.flush();
        for (ReportType type : ReportType.values()) {
            Report old = previousReports.get(type);
            old.setReplacedByReport(replacements.get(type));
        }
        auditService.workSession(session, AuditEventType.REPORT_CORRECTED, username, "ADMIN",
            "Создана исправляющая версия отчёта №" + revision + ". Причина: " + request.reason().trim());
        repository.flush();
        seasonAggregates.recalculateCurrent(session.getSettlement().getId());
        notifications.queue(session, "REPORT_CORRECTED",
            "Опубликована исправляющая версия отчёта №" + revision + ".");
        operationLifecycleService.synchronize(session);
        return publicReport;
    }

    @Transactional
    public void revoke(UUID sessionId, String reason, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        if (session.getStatus() != com.snowops.common.DomainEnums.WorkSessionStatus.PUBLISHED) {
            throw DomainException.conflict("REPORT_REVOKE_STATUS_INVALID",
                "Отозвать можно только опубликованный отчёт.");
        }
        if (reason == null || reason.isBlank()) {
            throw DomainException.badRequest("REPORT_REVOKE_REASON_REQUIRED", "Для отзыва отчёта укажите причину.");
        }
        Instant now = Instant.now();
        boolean changed = false;
        for (ReportType type : ReportType.values()) {
            Report report = resultRepository.latestReportIncludingRevoked(sessionId, type).orElse(null);
            if (report == null || (report.getStatus() != ReportStatus.PUBLISHED
                && report.getStatus() != ReportStatus.ARCHIVED)) continue;
            report.setStatus(ReportStatus.REVOKED);
            report.setRevokedAt(now);
            report.setRevokedBy(username);
            report.setCorrectionReason(reason.trim());
            changed = true;
        }
        if (!changed) throw DomainException.notFound("PUBLISHED_REPORT_NOT_FOUND", "Опубликованный отчёт не найден.");
        auditService.workSession(session, AuditEventType.REPORT_REVOKED, username, "ADMIN",
            "Опубликованный отчёт отозван без удаления истории. Причина: " + reason.trim());
        repository.flush();
        seasonAggregates.recalculateCurrent(session.getSettlement().getId());
        notifications.queue(session, "REPORT_REVOKED",
            "Опубликованный отчёт отозван. Причина: " + reason.trim());
        operationLifecycleService.synchronize(session);
    }

    private PublishedReportSnapshot correctedSnapshot(PublishedReportSnapshot previous,
                                                       ReportCorrectionRequest request,
                                                       String username,
                                                       List<com.snowops.model.EvidenceMedia> evidence) {
        PublishedReportSnapshot.SessionSnapshot oldSession = previous.session();
        PublishedReportSnapshot.SessionSnapshot correctedSession = new PublishedReportSnapshot.SessionSnapshot(
            oldSession.id(), oldSession.status(), oldSession.sessionMode(), oldSession.reason(), oldSession.weather(), oldSession.cleaningPlanId(),
            oldSession.cleaningPlanName(), oldSession.cleaningPlanDescription(), oldSession.contractorId(),
            oldSession.contractorName(), oldSession.vehicleId(), oldSession.vehicleName(), oldSession.vehiclePlateNumber(),
            oldSession.driverName(), oldSession.startedAt(), oldSession.endedAt(), oldSession.pausedSeconds(),
            oldSession.plannedComment(), oldSession.driverComment(),
            request.adminComment() == null ? oldSession.adminComment() : request.adminComment(),
            request.publicComment() == null ? oldSession.publicComment() : request.publicComment(),
            oldSession.createdByUsername(), oldSession.driverConsentAcceptedAt(), oldSession.driverConsentName(),
            oldSession.driverConsentTextVersion());
        PublishedReportSnapshot.CostSnapshot correctedCost = previous.cost();
        // A normal report correction may update narrative fields only. Published
        // finance requires a separate two-person workflow and is intentionally not
        // exposed through this DTO, so the signed financial snapshot remains unchanged.
        return new PublishedReportSnapshot(ReportSnapshotService.CURRENT_VERSION, Instant.now(), username,
            previous.settlement(), correctedSession, correctedCost, previous.metrics(), previous.roads(),
            snapshotService.evidenceSnapshots(evidence, previous.roads()));
    }

    private Report upsert(WorkSession session,
                          ReportType type,
                          ReportStatus status,
                          String summary,
                          String publicUrl,
                          Instant publishedAt) {
        Report report = resultRepository.report(session.getId(), type).orElseGet(Report::new);
        if (report.getId() != null && report.getStatus() == ReportStatus.PUBLISHED && status != ReportStatus.PUBLISHED) {
            throw DomainException.conflict("PUBLISHED_REPORT_IMMUTABLE",
                "Опубликованный отчёт нельзя перезаписать черновиком.");
        }
        if (report.getId() == null) {
            report.setWorkSession(session);
            report.setType(type);
        }
        report.setStatus(status);
        report.setTitle((session.getSessionMode() == com.snowops.common.DomainEnums.WorkSessionMode.TEST ? "Тестовый выезд — " : "Уборка — ")
            + session.getSettlement().getName());
        report.setSummary(summary);
        report.setPublicUrl(publicUrl);
        report.setGeneratedAt(Instant.now());
        report.setPublishedAt(status == ReportStatus.PUBLISHED ? publishedAt : null);
        return repository.save(report);
    }

    private String correctedSummary(ReportType type, PublishedReportSnapshot snapshot,
                                    int revision, String reason) {
        var session = snapshot.session();
        var cost = snapshot.cost();
        var metrics = snapshot.metrics();
        String calculated = cost == null ? "не рассчитана"
            : MoneySupport.kopecksToRubles(cost.calculatedAmountKopecks()) + " ₽";
        String approved = cost == null || cost.approvedAmountKopecks() == null ? calculated
            : MoneySupport.kopecksToRubles(cost.approvedAmountKopecks()) + " ₽";
        String correction = " Исправляющая версия " + revision + ". Причина: " + reason + ".";
        return switch (type) {
            case ADMIN -> String.format(Locale.forLanguageTag("ru"),
                "%s. Подтверждено участков: %d из %d, спорных: %d. Расчётная стоимость: %s.%s",
                session.reason(), metrics.coveredSegments(), metrics.totalSegments(), metrics.disputedSegments(),
                calculated, correction);
            case PUBLIC -> String.format(Locale.forLanguageTag("ru"),
                "%s Пройдено %.0f%% приоритетных дорог. Спорных участков: %d. Утверждённая стоимость: %s.%s%s",
                session.reason(), metrics.priorityCoveragePercent(), metrics.disputedSegments(), approved,
                session.publicComment() == null || session.publicComment().isBlank() ? "" : " " + session.publicComment(),
                correction);
            case CONTRACTOR -> String.format(Locale.forLanguageTag("ru"),
                "Маршрут содержит %d участков. Время смены: %s мин, активное движение: %s мин. Утверждённая стоимость: %s.%s",
                metrics.totalSegments(), cost == null ? "—" : cost.totalMinutes(),
                cost == null ? "—" : cost.activeMovementMinutes(), approved, correction);
        };
    }

    private String adminSummary(WorkSession session, List<WorkSessionRoadScope> scopes,
                                List<SegmentCoverage> coverage, CostCalculation cost) {
        long covered = coverage.stream().filter(item -> finalStatus(item) == CoverageStatus.COVERED).count();
        long disputed = coverage.stream().filter(item -> finalStatus(item) == CoverageStatus.DISPUTED
            || finalStatus(item) == CoverageStatus.PARTIALLY_COVERED).count();
        String costText = cost == null ? "не рассчитана" : MoneySupport.kopecksToRubles(cost.getCalculatedAmountKopecks()) + " ₽";
        return String.format(Locale.forLanguageTag("ru"),
            "%s. Сегментов с подтверждённым проходом: %d из %d. Спорных/частичных: %d. Расчётная стоимость: %s. %s",
            session.getReason(), covered, scopes.size(), disputed, costText, ApiMapper.COST_DISCLAIMER);
    }

    private String publicSummary(WorkSession session, List<WorkSessionRoadScope> scopes,
                                 List<SegmentCoverage> coverage, CostCalculation cost) {
        double priorityCoverage = weightedCoverage(scopes, coverage, List.of(RoadPriority.CRITICAL, RoadPriority.MAIN));
        long disputed = coverage.stream().filter(item -> finalStatus(item) == CoverageStatus.DISPUTED
            || finalStatus(item) == CoverageStatus.PARTIALLY_COVERED).count();
        String costLabel = cost != null && cost.getApprovedAmountKopecks() != null ? "Утверждённая стоимость" : "Расчётная стоимость";
        String costText = cost == null ? "пока не рассчитана" : MoneySupport.kopecksToRubles(
            cost.getApprovedAmountKopecks() == null ? cost.getCalculatedAmountKopecks() : cost.getApprovedAmountKopecks()) + " ₽";
        String comment = session.getPublicComment() == null ? "" : " " + session.getPublicComment();
        return String.format(Locale.forLanguageTag("ru"),
            "%s Пройдено %.0f%% приоритетных дорог. Спорных участков: %d. %s: %s.%s",
            session.getReason(), priorityCoverage, disputed, costLabel, costText, comment);
    }

    private String contractorSummary(WorkSession session, List<WorkSessionRoadScope> scopes, CostCalculation cost) {
        String costText = cost == null ? "не рассчитана" : MoneySupport.kopecksToRubles(cost.getCalculatedAmountKopecks()) + " ₽";
        return String.format(Locale.forLanguageTag("ru"),
            "Маршрут содержит %d участков. Время смены: %s мин, активное движение: %s мин. Расчётная стоимость: %s.",
            scopes.size(), cost == null ? "—" : cost.getTotalMinutes(),
            cost == null ? "—" : cost.getActiveMovementMinutes(), costText);
    }

    private double weightedCoverage(List<WorkSessionRoadScope> scopes, List<SegmentCoverage> coverage,
                                    List<RoadPriority> priorities) {
        Map<UUID, SegmentCoverage> byRoad = coverage.stream().collect(Collectors.toMap(
            item -> item.getRoadSegment().getId(), Function.identity(), (left, right) -> left));
        double length = scopes.stream()
            .filter(WorkSessionRoadScope::isWinterActiveSnapshot)
            .filter(item -> priorities.contains(item.getPrioritySnapshot()))
            .mapToDouble(WorkSessionRoadScope::getLengthSnapshot)
            .sum();
        if (length <= 0) return 0;
        double covered = scopes.stream()
            .filter(WorkSessionRoadScope::isWinterActiveSnapshot)
            .filter(item -> priorities.contains(item.getPrioritySnapshot()))
            .mapToDouble(item -> item.getLengthSnapshot() * finalCoveragePercent(byRoad.get(item.getRoadSegment().getId())) / 100.0)
            .sum();
        return covered / length * 100.0;
    }

    private CoverageStatus finalStatus(SegmentCoverage coverage) {
        return coverage.getFinalStatus() == null ? coverage.getCoverageStatus() : coverage.getFinalStatus();
    }

    private double finalCoveragePercent(SegmentCoverage coverage) {
        if (coverage == null) return 0;
        double automatic = coverage.getAutomaticCoveragePercent();
        if (!coverage.isManualOverride()) return automatic;
        return CoverageService.effectiveFinalCoveragePercent(finalStatus(coverage), automatic);
    }

}
