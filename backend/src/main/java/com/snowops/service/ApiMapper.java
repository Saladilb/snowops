package com.snowops.service;

import com.snowops.common.DomainEnums.PublicRoadStatus;
import com.snowops.common.MoneySupport;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.AuditEvent;
import com.snowops.model.CleaningPlan;
import com.snowops.model.Contractor;
import com.snowops.model.CostCalculation;
import com.snowops.model.GpsPoint;
import com.snowops.model.EvidenceMedia;
import com.snowops.model.Report;
import com.snowops.model.RoadSegment;
import com.snowops.model.SegmentCoverage;
import com.snowops.model.Settlement;
import com.snowops.model.Vehicle;
import com.snowops.model.WeatherEvent;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.AuditEventView;
import com.snowops.web.ApiModels.CleaningPlanView;
import com.snowops.web.ApiModels.ContractorView;
import com.snowops.web.ApiModels.CoordinateDto;
import com.snowops.web.ApiModels.CostView;
import com.snowops.web.ApiModels.CoverageView;
import com.snowops.web.ApiModels.EvidenceMediaView;
import com.snowops.web.ApiModels.GpsPointView;
import com.snowops.web.ApiModels.ReportView;
import com.snowops.web.ApiModels.QualityWarning;
import com.snowops.web.ApiModels.RoadSegmentView;
import com.snowops.web.ApiModels.SettlementView;
import com.snowops.web.ApiModels.VehicleView;
import com.snowops.web.ApiModels.WeatherEventView;
import com.snowops.web.ApiModels.WorkSessionView;
import org.locationtech.jts.geom.Coordinate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Component
public class ApiMapper {
    public static final String COST_DISCLAIMER =
        "Расчётная стоимость по данным системы. Итоговая сумма утверждается ответственным лицом.";

    private final SnowOpsRepository repository;
    private final TrackingRepository trackingRepository;
    private final WorkResultRepository resultRepository;
    private final DriverLinkService driverLinkService;

    public ApiMapper(SnowOpsRepository repository,
                     TrackingRepository trackingRepository,
                     WorkResultRepository resultRepository,
                     DriverLinkService driverLinkService) {
        this.repository = repository;
        this.trackingRepository = trackingRepository;
        this.resultRepository = resultRepository;
        this.driverLinkService = driverLinkService;
    }

    public SettlementView settlement(Settlement value) {
        return new SettlementView(
            value.getId(), value.getOrganization().getId(), value.getName(), value.getAddressText(), value.getRegion(),
            value.getCityOrDistrict(), value.getTimezone(), value.getMapCenterLat(), value.getMapCenterLon(),
            value.getMapZoom(), value.getPublicSlug(), value.isPublicEnabled(), value.getProductMode(),
            value.getPublicVisibilityProfile(), value.isPublicCompactDefault(), value.getResidentIssueIntakeMode(),
            value.isResidentIssuePhotoEnabled(), value.getHomesCount(),
            value.getGpsRetentionDays(), value.getReportRetentionDays(), value.getEvidenceRetentionHours(),
            repository.roadCount(value.getId()), repository.workSessionCount(value.getId()), value.getVersion());
    }

    public RoadSegmentView road(RoadSegment value) {
        return road(value, null, null, null);
    }

    public RoadSegmentView road(RoadSegment value,
                                PublicRoadStatus status,
                                Double coveragePercent,
                                Double evidenceScore) {
        List<CoordinateDto> coordinates = Arrays.stream(value.getGeometry().getCoordinates())
            .map(this::coordinate)
            .toList();
        return new RoadSegmentView(
            value.getId(), value.getName(), coordinates, value.getLengthMeters(), value.getPriority(),
            value.isWinterActive(), value.getNotes(), status, coveragePercent, evidenceScore);
    }

    public ContractorView contractor(Contractor value) {
        return new ContractorView(
            value.getId(), value.getName(), value.getContactName(), value.getPhone(), value.getNotes(),
            MoneySupport.kopecksToRubles(value.getDefaultHourlyRateKopecks()), value.getMinBillableMinutes());
    }

    public VehicleView vehicle(Vehicle value) {
        return new VehicleView(
            value.getId(), value.getContractor() == null ? null : value.getContractor().getId(), value.getName(),
            value.getType(), value.getPlateNumber(), value.getGpsSourceType(), value.isActive());
    }

    public WeatherEventView weather(WeatherEvent value) {
        return new WeatherEventView(
            value.getId(), value.getType(), value.getSource(), value.getStartedAt(), value.getEndedAt(),
            value.getForecastText(), value.getFactText(), value.getSnowDepthCm(), value.getPrecipitationMm(), value.getTemperatureC(),
            value.getWindMps(), value.getComment());
    }

    public CleaningPlanView cleaningPlan(CleaningPlan value) {
        var segments = repository.cleaningPlanSegments(value.getId());
        return new CleaningPlanView(
            value.getId(), value.getName(), value.getDescription(), value.isActive(),
            segments.size(), segments.stream().map(item -> item.getRoadSegment().getId()).toList());
    }

    public WorkSessionView workSession(WorkSession value, boolean details, boolean includeDriverCredential) {
        List<GpsPointView> track = details
            ? trackingRepository.gpsPoints(value.getId()).stream().map(this::gpsPoint).toList()
            : List.of();
        List<CoverageView> coverage = details
            ? resultRepository.coverages(value.getId()).stream().map(this::coverage).toList()
            : List.of();
        CostView cost = resultRepository.cost(value.getId()).map(this::cost).orElse(null);
        List<ReportView> reports = details
            ? Arrays.stream(com.snowops.common.DomainEnums.ReportType.values())
                .map(type -> resultRepository.report(value.getId(), type).orElse(null))
                .filter(item -> item != null)
                .map(this::report)
                .toList()
            : List.of();
        List<EvidenceMediaView> evidence = details
            ? resultRepository.evidence(value.getId(), 250).stream().map(item -> evidence(item, false)).toList()
            : List.of();
        List<AuditEventView> auditEvents = details
            ? resultRepository.auditEventsForSession(value.getId(), 500).stream().map(this::auditEvent).toList()
            : List.of();
        String driverPath = includeDriverCredential && value.getDriverTokenRevokedAt() == null
            && value.getDriverTokenExpiresAt() != null
            && value.getDriverTokenExpiresAt().isAfter(java.time.Instant.now())
            ? "/driver#token=" + driverLinkService.token(value)
            : null;
        return new WorkSessionView(
            value.getId(), value.getSettlement().getId(), value.getSettlement().getName(),
            value.getOperation() == null ? null : value.getOperation().getId(),
            value.getOperation() == null ? null : value.getOperation().getReason(),
            value.getCorrectiveParentSession() == null ? null : value.getCorrectiveParentSession().getId(),
            value.getSettlement().getTimezone(),
            value.getWeatherEvent() == null ? null : value.getWeatherEvent().getId(),
            value.getWeatherEvent() == null ? null : value.getWeatherEvent().getType(),
            value.getCleaningPlan() == null ? null : value.getCleaningPlan().getId(),
            frozen(value.getCleaningPlanNameSnapshot(), value.getCleaningPlan() == null ? null : value.getCleaningPlan().getName()),
            value.getContractor() == null ? null : value.getContractor().getId(),
            frozen(value.getContractorNameSnapshot(), value.getContractor() == null ? null : value.getContractor().getName()),
            value.getVehicle() == null ? null : value.getVehicle().getId(),
            frozen(value.getVehicleNameSnapshot(), value.getVehicle() == null ? null : value.getVehicle().getName()),
            value.getDriverName(), value.getStatus(), value.getSessionMode(), value.getReason(), value.getStartedAt(), value.getEndedAt(),
            value.getDriverInputDeadlineAt(), value.getDriverSyncReportedAt(), value.getDriverSyncConfirmedAt(),
            value.getDriverInputClosedAt(), value.getDriverInputClosedBy(), value.getDriverInputCloseReason(),
            value.getDriverPendingGpsCount(), value.getDriverPendingMediaCount(), value.getDriverLastLocalGpsAt(),
            MoneySupport.kopecksToRubles(value.getHourlyRateKopecks()), value.getMinBillableMinutes(),
            value.getBillingMode(), MoneySupport.kopecksToRubles(value.getFixedFeeKopecks()), value.getRoundingMinutes(),
            value.getPlannedComment(), value.getDriverComment(), value.getAdminComment(), value.getPublicComment(),
            value.getCreatedAt(), driverPath, value.getDriverTokenIssuedAt(), value.getDriverTokenExpiresAt(),
            value.getDriverTokenRevokedAt(), value.getGpsHealthStatus() == null ? null : value.getGpsHealthStatus().name(),
            value.getLastGpsReceivedAt(), value.getCoverageRecalculatedAt(), track, coverage, cost,
            qualityWarnings(value, track, coverage, cost), reports, includeDriverCredential,
            value.isMediaCaptureEnabled(), value.getPhotoIntervalSeconds(), value.isVideoCaptureEnabled(),
            value.getVideoClipSeconds(), value.getVideoIntervalSeconds(), evidence, auditEvents, value.getVersion());
    }

    private List<QualityWarning> qualityWarnings(WorkSession session,
                                                 List<GpsPointView> track,
                                                 List<CoverageView> coverage,
                                                 CostView cost) {
        List<QualityWarning> warnings = new ArrayList<>();
        if (session.getStartedAt() != null && track.isEmpty()) {
            warnings.add(new QualityWarning("NO_GPS", "HIGH",
                "Нет GPS-точек. Такой выезд нельзя использовать как доказательство прохода техники."));
        }
        long disputed = coverage.stream()
            .filter(item -> item.status() == com.snowops.common.DomainEnums.CoverageStatus.DISPUTED
                || item.status() == com.snowops.common.DomainEnums.CoverageStatus.PARTIALLY_COVERED)
            .count();
        if (disputed > 0) {
            warnings.add(new QualityWarning("DISPUTED_SEGMENTS", "MEDIUM",
                "Есть спорные или частично пройденные участки: " + disputed + ". Перед публикацией проверьте их вручную."));
        }
        long manual = coverage.stream().filter(CoverageView::manualOverride).count();
        if (manual > 0) {
            warnings.add(new QualityWarning("MANUAL_OVERRIDES", "INFO",
                "Есть ручные корректировки ответственного: " + manual + ". Они сохраняются в истории решений."));
        }
        if (session.getPausedSeconds() > 0) {
            warnings.add(new QualityWarning("PAUSES_EXCLUDED", "INFO",
                "Паузы исключены из покрытия и оплачиваемого времени: " + Math.round(session.getPausedSeconds() / 60.0) + " мин."));
        }
        if (cost != null && cost.totalMinutes() > 0 && cost.activeMovementMinutes() * 2 < cost.totalMinutes()) {
            warnings.add(new QualityWarning("LOW_ACTIVE_TIME", "MEDIUM",
                "Активное движение меньше половины времени выезда. Проверьте простои, связь и договорную логику оплаты."));
        }
        return warnings;
    }

    public GpsPointView gpsPoint(GpsPoint value) {
        return new GpsPointView(
            value.getRecordedAt(), value.getPosition().getY(), value.getPosition().getX(),
            value.getAccuracyM(), value.getSpeedMps());
    }

    public CoverageView coverage(SegmentCoverage value) {
        return new CoverageView(
            value.getRoadSegment().getId(),
            value.getRoadNameSnapshot() == null ? value.getRoadSegment().getName() : value.getRoadNameSnapshot(),
            value.getPrioritySnapshot() == null ? value.getRoadSegment().getPriority()
                : com.snowops.common.DomainEnums.RoadPriority.valueOf(value.getPrioritySnapshot()),
            finalCoverageStatus(value), finalCoveragePercent(value), value.getGpsPointsCount(), value.getEvidenceScore(),
            value.getFirstSeenAt(), value.getLastSeenAt(), value.getNotes(), value.isManualOverride(),
            value.getCoverageMethod() == null ? "GPS_PROXIMITY" : value.getCoverageMethod().name(),
            value.getConfidenceReason(), value.getMatchedDistanceMeters(), value.getMatchedDurationSeconds(),
            value.getLowAccuracyPointsCount(), value.getGpsGapCount(), value.getAutomaticStatus(),
            value.getAutomaticCoveragePercent(), value.getAutomaticEvidenceScore(), value.getFinalStatus(),
            value.getDecisionSource() == null ? null : value.getDecisionSource().name(), value.getOverrideReason(),
            value.getOverrideBy(), value.getOverrideAt(), value.getPassCount(), value.getLongestContinuousPassMeters(),
            value.getAmbiguousPointsCount(), value.getSuspiciousPointsCount(), value.getTrustedPointsCount(),
            value.getWeakPointsCount(), value.getVersion());
    }

    private com.snowops.common.DomainEnums.CoverageStatus finalCoverageStatus(SegmentCoverage value) {
        return value.getFinalStatus() == null ? value.getCoverageStatus() : value.getFinalStatus();
    }

    private double finalCoveragePercent(SegmentCoverage value) {
        if (!value.isManualOverride()) return value.getAutomaticCoveragePercent();
        return switch (finalCoverageStatus(value)) {
            case COVERED -> 100;
            case PARTIALLY_COVERED, DISPUTED -> value.getAutomaticCoveragePercent();
            case NOT_COVERED, UNREACHABLE, IGNORED -> 0;
        };
    }

    public CostView cost(CostCalculation value) {
        return new CostView(
            value.getTotalMinutes(), value.getActiveMovementMinutes(), value.getStoppedMinutes(),
            value.getBillableMinutes(), MoneySupport.kopecksToRubles(value.getHourlyRateKopecks()),
            value.getMinBillableMinutes(), value.getBillingMode(), MoneySupport.kopecksToRubles(value.getFixedFeeKopecks()),
            value.getRoundingMinutes(), MoneySupport.kopecksToRubles(value.getCalculatedAmountKopecks()),
            MoneySupport.kopecksToRubles(value.getContractorClaimedAmountKopecks()),
            MoneySupport.kopecksToRubles(value.getApprovedAmountKopecks()), value.getApprovalStatus(),
            value.getAdjustmentReason(), COST_DISCLAIMER, value.getNightMinutes(), value.getNightRateMultiplierBps(),
            value.getClaimStatus() == null ? null : value.getClaimStatus().name(), value.getContractorClaimedAt(),
            value.getContractorClaimedBy(), MoneySupport.kopecksToRubles(value.getApprovalDeltaKopecks()),
            value.getFirstApprovedBy(), value.getFirstApprovedAt(), value.isSecondApprovalRequired(), value.getSecondApprovedBy(), value.getSecondApprovedAt(),
            MoneySupport.kopecksToRubles(value.getApprovalScopeExposureKopecks()),
            MoneySupport.kopecksToRubles(value.getApprovalThresholdKopecks()), value.isSplitGuardTriggered());
    }

    public AuditEventView auditEvent(AuditEvent value) {
        return new AuditEventView(value.getId(), value.getEventType(), value.getActor(), value.getActorRole(),
            value.getDetails(), value.getCreatedAt());
    }

    public ReportView report(Report value) {
        var snapshot = value.getReportSnapshot();
        return new ReportView(
            value.getId(), value.getType(), value.getStatus(), value.getTitle(), value.getSummary(),
            value.getPublicUrl(), value.getGeneratedAt(), value.getPublishedAt(),
            snapshot == null ? value.getSnapshotSha256() : snapshot.getSnapshotSha256(),
            snapshot == null ? value.getSnapshotVersion() : snapshot.getSchemaVersion(), value.getPublishedBy(),
            value.getRevision(), value.getSupersedesReport() == null ? null : value.getSupersedesReport().getId(),
            value.getReplacedByReport() == null ? null : value.getReplacedByReport().getId(),
            value.getCorrectionReason(), value.getRevokedAt(), value.getRevokedBy(),
            snapshot == null ? null : snapshot.getSnapshotHmacSha256());
    }

    public EvidenceMediaView evidence(EvidenceMedia value, boolean publicView) {
        Double lat = value.getPosition() == null ? null : value.getPosition().getY();
        Double lon = value.getPosition() == null ? null : value.getPosition().getX();
        boolean available = value.getStatus() != com.snowops.common.DomainEnums.EvidenceStatus.EXPIRED
            && value.getExpiresAt().isAfter(java.time.Instant.now());
        String contentUrl = !available ? null : publicView
            ? "/public/evidence/" + value.getId() + "/content"
            : "/api/evidence/" + value.getId() + "/content";
        return new EvidenceMediaView(
            value.getId(), value.getWorkSession().getId(),
            value.getRoadSegment() == null ? null : value.getRoadSegment().getId(),
            value.getRoadSegment() == null ? null : value.getRoadSegment().getName(),
            value.getMediaType(), value.getStatus(), value.getCapturedAt(), lat, lon, value.getAccuracyM(),
            value.getDurationSeconds(), value.getMimeType(), value.getSizeBytes(), value.isPublicVisible(),
            value.getModerationNote(), value.getExpiresAt(), contentUrl);
    }

    private String frozen(String snapshot, String fallback) {
        return snapshot != null ? snapshot : fallback;
    }

    private CoordinateDto coordinate(Coordinate coordinate) {
        return new CoordinateDto(coordinate.getY(), coordinate.getX());
    }
}
