package com.snowops.service;

import com.snowops.common.DomainException;
import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.PublicRoadStatus;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.common.DomainEnums.RoadPriority;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.MoneySupport;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.OperationsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.Report;
import com.snowops.model.RoadSegment;
import com.snowops.model.SegmentCoverage;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import com.snowops.model.WorkSessionRoadScope;
import com.snowops.web.ApiModels.CoordinateDto;
import com.snowops.web.ApiModels.CostView;
import com.snowops.web.ApiModels.EvidenceMediaView;
import com.snowops.web.ApiModels.PublicMetrics;
import com.snowops.web.ApiModels.PublicRoadSummary;
import com.snowops.web.ApiModels.PublicShareView;
import com.snowops.web.ApiModels.PublicSessionView;
import com.snowops.web.ApiModels.PublicSettlementView;
import com.snowops.web.ApiModels.RoadSegmentView;
import com.snowops.web.ResidentIssueApiModels.ResidentIssueView;
import com.snowops.web.ApiModels.SettlementView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class PublicViewService {

    private final SnowOpsRepository repository;
    private final OperationsRepository operationsRepository;
    private final TrackingRepository trackingRepository;
    private final WorkResultRepository resultRepository;
    private final ApiMapper mapper;
    private final CoverageService coverageService;
    private final ReportSnapshotService snapshotService;
    private final SeasonAggregateService seasonAggregates;
    private final PublicSeasonProjectionService seasonProjection;
    private final ResidentIssueService residentIssues;
    private final PublicVisibilityService visibility;
    private final PublicRoadPresentationService presentation;
    private final PublicReportAccessPolicy publicReportAccessPolicy;

    public PublicViewService(SnowOpsRepository repository,
                             OperationsRepository operationsRepository,
                             TrackingRepository trackingRepository,
                             WorkResultRepository resultRepository,
                             ApiMapper mapper,
                             CoverageService coverageService,
                             ReportSnapshotService snapshotService,
                             SeasonAggregateService seasonAggregates,
                             PublicSeasonProjectionService seasonProjection,
                             ResidentIssueService residentIssues,
                             PublicVisibilityService visibility,
                             PublicRoadPresentationService presentation,
                             PublicReportAccessPolicy publicReportAccessPolicy) {
        this.repository = repository;
        this.operationsRepository = operationsRepository;
        this.trackingRepository = trackingRepository;
        this.resultRepository = resultRepository;
        this.mapper = mapper;
        this.coverageService = coverageService;
        this.snapshotService = snapshotService;
        this.seasonAggregates = seasonAggregates;
        this.seasonProjection = seasonProjection;
        this.residentIssues = residentIssues;
        this.visibility = visibility;
        this.presentation = presentation;
        this.publicReportAccessPolicy = publicReportAccessPolicy;
    }

    @Transactional(readOnly = true)
    public PublicSettlementView settlement(String slug) {
        Settlement settlement = requirePublicSettlement(slug);
        Instant cutoff = Instant.now().minus(Duration.ofDays(Math.max(1, settlement.getReportRetentionDays())));
        WorkSession current = repository.latestPublicVisibleWorkSession(settlement.getId(), cutoff).orElse(null);
        if (current == null && settlement.getProductMode() == com.snowops.common.DomainEnums.ProductMode.FIRST_SNOWFALL) {
            current = repository.latestPublishedActivationSession(settlement.getId(), cutoff).orElse(null);
        }
        return settlementView(settlement, current);
    }

    @Transactional(readOnly = true)
    public PublicSettlementView settlement(String slug, UUID sessionId) {
        Settlement settlement = requirePublicSettlement(slug);
        WorkSession selected = repository.require(WorkSession.class, sessionId);
        Report currentReport = resultRepository.report(selected.getId(), ReportType.PUBLIC).orElse(null);
        Instant cutoff = Instant.now().minus(Duration.ofDays(Math.max(1, settlement.getReportRetentionDays())));
        if (!selected.getSettlement().getId().equals(settlement.getId())
            || !publicReportAccessPolicy.allowsPublicSessionUrl(selected)
            || selected.getStatus() != WorkSessionStatus.PUBLISHED
            || currentReport == null || currentReport.getStatus() != com.snowops.common.DomainEnums.ReportStatus.PUBLISHED
            || currentReport.getReportSnapshot() == null
            || currentReport.getPublishedAt() == null || currentReport.getPublishedAt().isBefore(cutoff)) {
            throw DomainException.notFound("PUBLISHED_REPORT_NOT_FOUND", "Опубликованный отчёт не найден или срок публичного хранения истёк.");
        }
        return settlementView(settlement, selected);
    }

    private PublicSettlementView settlementView(Settlement settlement, WorkSession current) {
        Optional<PublishedReportSnapshot> currentSnapshot = current == null || current.getStatus() != WorkSessionStatus.PUBLISHED
            ? Optional.empty() : Optional.of(requireSignedSnapshot(current));
        List<RoadSegmentView> roads = currentSnapshot
            .map(snapshot -> snapshot.roads().stream().map(this::snapshotRoad).toList())
            .orElseGet(() -> liveRoads(settlement, current));
        roads = roads.stream().map(road -> visibility.road(settlement, road)).toList();

        Instant reportCutoff = Instant.now().minus(Duration.ofDays(Math.max(1, settlement.getReportRetentionDays())));
        List<WorkSession> publishedSessions = repository.publishedWorkSessions(settlement.getId(), reportCutoff, 10);
        List<PublicSessionView> history = publishedSessions.stream().map(session -> visibility.session(settlement, publicSession(session))).toList();
        SeasonAggregateService.Aggregate aggregate = seasonAggregates.current(settlement.getId());
        SettlementView publicSettlement = currentSnapshot
            .map(snapshot -> publicSettlement(snapshot.settlement(), roads.size(), aggregate.publishedSessions(), settlement))
            .orElseGet(() -> publicSettlement(settlement, roads.size(), aggregate.publishedSessions()));

        PublicRoadSummary roadSummary = presentation.summary(current, roads);
        PublicShareView share = presentation.share(settlement, current, roadSummary);
        List<ResidentIssueView> publicIssues = residentIssues.publicOpen(settlement.getId(), 20);
        boolean financeVisible = visibility.financeVisible(settlement.getPublicVisibilityProfile());
        return new PublicSettlementView(
            publicSettlement,
            presentation.winterStatus(current),
            current == null ? null : visibility.session(settlement, publicSession(current)),
            roads,
            roadSummary,
            share,
            publicIssues,
            residentIssues.summary(publicIssues),
            residentIssues.intakeOpen(settlement),
            residentIssues.intakeMessage(settlement),
            history,
            financeVisible ? seasonProjection.summary(settlement, aggregate) : null,
            financeVisible ? seasonAggregates.closedHistory(settlement.getId(), 8).stream()
                .filter(item -> aggregate.seasonBudgetId() == null || !item.seasonBudgetId().equals(aggregate.seasonBudgetId()))
                .map(item -> seasonProjection.archive(settlement, item)).toList() : List.of(),
            "Карта показывает зафиксированный проход техники с учётом точности GPS. Во время активного выезда это предварительные данные; после публикации — проверенный снимок отчёта. Статус дороги не является автоматической оценкой качества уборки."
        );
    }

    private List<RoadSegmentView> liveRoads(Settlement settlement, WorkSession current) {
        boolean exposeCurrentEvidence = current != null && switch (current.getStatus()) {
            case ACTIVE, PAUSED, PUBLISHED -> true;
            case PLANNED, COMPLETED, REVIEWED, CANCELLED -> false;
        };
        List<SegmentCoverage> currentCoverage = exposeCurrentEvidence ? resultRepository.coverages(current.getId()) : List.of();
        Map<UUID, SegmentCoverage> coverageByRoad = currentCoverage.stream()
            .collect(Collectors.toMap(item -> item.getRoadSegment().getId(), Function.identity()));
        UUID activeRoadId = current != null && current.getStatus() == WorkSessionStatus.ACTIVE
            ? trackingRepository.closestRoadToLatestPoint(current.getId(), coverageService.configuredDistanceMeters()).orElse(null)
            : null;
        List<WorkSessionRoadScope> frozenScope = current == null
            ? List.of() : operationsRepository.roadScope(current.getId());
        if (!frozenScope.isEmpty()) {
            return frozenScope.stream()
                .map(scope -> publicScopeRoad(scope, current, coverageByRoad.get(scope.getRoadSegment().getId()), activeRoadId))
                .toList();
        }
        return repository.roads(settlement.getId()).stream()
            .map(road -> publicRoad(road, current, coverageByRoad.get(road.getId()), activeRoadId)).toList();
    }

    private Optional<PublishedReportSnapshot> snapshot(WorkSession session) {
        return resultRepository.report(session.getId(), ReportType.PUBLIC)
            .filter(report -> report.getStatus() == com.snowops.common.DomainEnums.ReportStatus.PUBLISHED
                && report.getReportSnapshot() != null)
            .flatMap(snapshotService::read);
    }

    private PublishedReportSnapshot requireSignedSnapshot(WorkSession session) {
        return snapshot(session).orElseThrow(() -> DomainException.serviceUnavailable(
            "PUBLISHED_REPORT_SNAPSHOT_UNAVAILABLE",
            "Подписанный снимок опубликованного отчёта отсутствует или недоступен. Публичные данные не будут построены из изменяемых таблиц."));
    }

    private Settlement requirePublicSettlement(String slug) {
        Settlement settlement = repository.settlementBySlug(slug)
            .orElseThrow(() -> DomainException.notFound("PUBLIC_SETTLEMENT_NOT_FOUND", "Публичная страница посёлка не найдена."));
        if (!settlement.isPublicEnabled()) throw DomainException.notFound("PUBLIC_SETTLEMENT_NOT_FOUND", "Публичная страница посёлка не найдена.");
        return settlement;
    }

    private RoadSegmentView snapshotRoad(PublishedReportSnapshot.RoadSnapshot road) {
        return new RoadSegmentView(
            road.id(), road.name(), road.coordinates().stream().map(c -> new CoordinateDto(c.lat(), c.lon())).toList(),
            road.lengthMeters(), road.priority(), road.winterActive(), null, road.publicStatus(),
            road.coveragePercent(), road.evidenceScore());
    }


    private RoadSegmentView publicScopeRoad(WorkSessionRoadScope scope, WorkSession session,
                                            SegmentCoverage coverage, UUID activeRoadId) {
        UUID roadId = scope.getRoadSegment().getId();
        PublicRoadStatus status;
        if (!scope.isWinterActiveSnapshot() || scope.getPrioritySnapshot() == RoadPriority.DO_NOT_CLEAN) {
            status = PublicRoadStatus.NOT_IN_SCOPE;
        } else if (activeRoadId != null && activeRoadId.equals(roadId)) {
            status = PublicRoadStatus.IN_PROGRESS;
        } else if (coverage != null) {
            status = switch (coverage.getCoverageStatus()) {
                case COVERED -> PublicRoadStatus.LIKELY_CLEANED;
                case PARTIALLY_COVERED, DISPUTED -> PublicRoadStatus.DISPUTED;
                case UNREACHABLE -> PublicRoadStatus.BLOCKED;
                case IGNORED -> PublicRoadStatus.NOT_IN_SCOPE;
                case NOT_COVERED -> pendingOrNotCleaned(session);
            };
        } else {
            status = pendingOrNotCleaned(session);
        }
        List<CoordinateDto> coordinates = java.util.Arrays.stream(scope.getGeometrySnapshot().getCoordinates())
            .map(point -> new CoordinateDto(point.getY(), point.getX())).toList();
        return new RoadSegmentView(roadId, scope.getRoadNameSnapshot(), coordinates,
            scope.getLengthSnapshot(), scope.getPrioritySnapshot(), scope.isWinterActiveSnapshot(), null,
            status, coverage == null ? null : coverage.getCoveragePercent(),
            coverage == null ? null : coverage.getEvidenceScore());
    }

    private RoadSegmentView publicRoad(RoadSegment road, WorkSession session, SegmentCoverage coverage, UUID activeRoadId) {
        PublicRoadStatus status;
        if (!road.isWinterActive() || road.getPriority() == RoadPriority.DO_NOT_CLEAN) status = PublicRoadStatus.NOT_IN_SCOPE;
        else if (activeRoadId != null && activeRoadId.equals(road.getId())) status = PublicRoadStatus.IN_PROGRESS;
        else if (coverage != null) {
            status = switch (coverage.getCoverageStatus()) {
                case COVERED -> PublicRoadStatus.LIKELY_CLEANED;
                case PARTIALLY_COVERED, DISPUTED -> PublicRoadStatus.DISPUTED;
                case UNREACHABLE -> PublicRoadStatus.BLOCKED;
                case IGNORED -> PublicRoadStatus.NOT_IN_SCOPE;
                case NOT_COVERED -> pendingOrNotCleaned(session);
            };
        } else status = pendingOrNotCleaned(session);
        RoadSegmentView mapped = mapper.road(road, status, coverage == null ? null : coverage.getCoveragePercent(),
            coverage == null ? null : coverage.getEvidenceScore());
        return new RoadSegmentView(mapped.id(), mapped.name(), mapped.coordinates(), mapped.lengthMeters(), mapped.priority(),
            mapped.winterActive(), null, mapped.publicStatus(), mapped.coveragePercent(), mapped.evidenceScore());
    }

    private PublicRoadStatus pendingOrNotCleaned(WorkSession session) {
        if (session == null) return PublicRoadStatus.NOT_CLEANED;
        return switch (session.getStatus()) {
            case PLANNED, ACTIVE, PAUSED, COMPLETED, REVIEWED -> PublicRoadStatus.PLANNED;
            case PUBLISHED -> PublicRoadStatus.NOT_CLEANED;
            case CANCELLED -> PublicRoadStatus.NOT_IN_SCOPE;
        };
    }

    private PublicSessionView publicSession(WorkSession session) {
        if (session.getStatus() != WorkSessionStatus.PUBLISHED) {
            return new PublicSessionView(session.getId(), session.getStatus(), session.getSessionMode(), session.getReason(),
                session.getWeatherEvent() == null ? null : session.getWeatherEvent().getType(),
                session.getStartedAt(), session.getEndedAt(), null, null,
                new PublicMetrics(0, 0, 0, null, null, null), List.of());
        }
        return publicSession(requireSignedSnapshot(session), session.getId());
    }

    private PublicSessionView publicSession(PublishedReportSnapshot snapshot, UUID sessionId) {
        var session = snapshot.session();
        var cost = snapshot.cost();
        BigDecimal calculated = cost == null ? null : MoneySupport.kopecksToRubles(cost.calculatedAmountKopecks());
        BigDecimal approved = cost == null || cost.approvedAmountKopecks() == null ? null : MoneySupport.kopecksToRubles(cost.approvedAmountKopecks());
        BigDecimal perHome = snapshot.metrics().costPerHomeKopecks() == null ? null
            : MoneySupport.kopecksToRubles(snapshot.metrics().costPerHomeKopecks());
        PublicMetrics metrics = new PublicMetrics(snapshot.metrics().priorityCoveragePercent(), snapshot.metrics().residentialCoveragePercent(),
            snapshot.metrics().disputedSegments(), calculated, approved, perHome);
        List<EvidenceMediaView> evidence;
        if (snapshot.version() >= 6) {
            java.util.Set<UUID> currentlyVisible = resultRepository.publicEvidenceForSnapshot(sessionId).stream()
                .map(com.snowops.model.EvidenceMedia::getId).collect(java.util.stream.Collectors.toSet());
            evidence = java.util.Optional.ofNullable(snapshot.evidence()).orElseGet(List::of).stream()
                .filter(item -> currentlyVisible.contains(item.id()))
                .filter(item -> item.expiresAt() == null || item.expiresAt().isAfter(Instant.now()))
                .limit(20)
                .map(this::publicEvidence)
                .toList();
        } else {
            // Evidence was not part of snapshot schemas before v6. Never rebuild a
            // published evidence list from mutable live rows. A corrected v6+ report
            // is required before media can be exposed publicly.
            evidence = List.of();
        }
        return new PublicSessionView(session.id(), WorkSessionStatus.PUBLISHED,
            session.sessionMode() == null ? com.snowops.common.DomainEnums.WorkSessionMode.REAL : session.sessionMode(), session.reason(), session.weather() == null ? null : session.weather().type(),
            session.startedAt(), session.endedAt(), session.publicComment(), snapshotCost(cost), metrics, evidence);
    }

    private SettlementView publicSettlement(Settlement settlement, int roadsCount, int publishedSessionsCount) {
        var mapped = mapper.settlement(settlement);
        return new SettlementView(mapped.id(), null, mapped.name(), mapped.addressText(), mapped.region(), mapped.cityOrDistrict(),
            mapped.timezone(), mapped.mapCenterLat(), mapped.mapCenterLon(), mapped.mapZoom(), mapped.publicSlug(), mapped.publicEnabled(),
            mapped.productMode(), mapped.publicVisibilityProfile(), mapped.publicCompactDefault(),
            mapped.residentIssueIntakeMode(), mapped.residentIssuePhotoEnabled(), mapped.homesCount(),
            mapped.gpsRetentionDays(), mapped.reportRetentionDays(), mapped.evidenceRetentionHours(), roadsCount, publishedSessionsCount, 0L);
    }

    private SettlementView publicSettlement(PublishedReportSnapshot.SettlementSnapshot snapshot,
                                            int roadsCount,
                                            int publishedSessionsCount,
                                            Settlement current) {
        return new SettlementView(snapshot.id(), null, snapshot.name(), snapshot.addressText(), snapshot.region(), snapshot.cityOrDistrict(),
            snapshot.timezone(), snapshot.mapCenterLat(), snapshot.mapCenterLon(), snapshot.mapZoom(), snapshot.publicSlug(), true,
            current.getProductMode(), current.getPublicVisibilityProfile(), current.isPublicCompactDefault(),
            current.getResidentIssueIntakeMode(), current.isResidentIssuePhotoEnabled(), snapshot.homesCount(),
            current.getGpsRetentionDays(), current.getReportRetentionDays(), current.getEvidenceRetentionHours(),
            roadsCount, publishedSessionsCount, 0L);
    }

    private EvidenceMediaView publicEvidence(PublishedReportSnapshot.EvidenceSnapshot evidence) {
        return new EvidenceMediaView(evidence.id(), null, null, evidence.roadSegmentName(), evidence.mediaType(),
            com.snowops.common.DomainEnums.EvidenceStatus.APPROVED, evidence.capturedAt(), null, null, null,
            evidence.durationSeconds(), evidence.mimeType(), evidence.sizeBytes(), true, null, evidence.expiresAt(),
            "/public/evidence/" + evidence.id() + "/content");
    }

    private CostView snapshotCost(PublishedReportSnapshot.CostSnapshot cost) {
        if (cost == null) return null;
        return new CostView(cost.totalMinutes(), cost.activeMovementMinutes(), cost.stoppedMinutes(), cost.billableMinutes(),
            MoneySupport.kopecksToRubles(cost.hourlyRateKopecks()), cost.minBillableMinutes(), cost.billingMode(),
            MoneySupport.kopecksToRubles(cost.fixedFeeKopecks()), cost.roundingMinutes(),
            MoneySupport.kopecksToRubles(cost.calculatedAmountKopecks()), null,
            MoneySupport.kopecksToRubles(cost.approvedAmountKopecks()), ApprovalStatus.valueOf(cost.approvalStatus()),
            null, ApiMapper.COST_DISCLAIMER, cost.nightMinutes(), cost.nightRateMultiplierBps(), cost.claimStatus(),
            cost.contractorClaimedAt(), null, MoneySupport.kopecksToRubles(cost.approvalDeltaKopecks()), null,
            cost.firstApprovedAt(), cost.secondApprovalRequired(), null, cost.secondApprovedAt(),
            java.math.BigDecimal.ZERO, null, false);
    }

}
