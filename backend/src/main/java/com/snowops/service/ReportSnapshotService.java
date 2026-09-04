package com.snowops.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snowops.common.DomainEnums.CoverageStatus;
import com.snowops.common.DomainEnums.PublicRoadStatus;
import com.snowops.common.DomainEnums.RoadPriority;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.CostCalculation;
import com.snowops.model.EvidenceMedia;
import com.snowops.model.Report;
import com.snowops.model.ReportSnapshotDocument;
import com.snowops.model.SegmentCoverage;
import com.snowops.model.WorkSession;
import com.snowops.model.WorkSessionRoadScope;
import org.locationtech.jts.geom.Coordinate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ReportSnapshotService {
    public static final int CURRENT_VERSION = 7;
    private static final EnumSet<RoadPriority> PRIORITY_ROADS = EnumSet.of(RoadPriority.CRITICAL, RoadPriority.MAIN);
    private static final EnumSet<RoadPriority> RESIDENTIAL_ROADS = EnumSet.of(RoadPriority.RESIDENTIAL);

    private final ObjectMapper objectMapper;
    private final SnowOpsRepository repository;
    private final byte[] hmacSecret;

    public ReportSnapshotService(ObjectMapper objectMapper,
                                 SnowOpsRepository repository,
                                 @Value("${snowops.reports.hmac-secret:change-me-in-production}") String hmacSecret) {
        this.objectMapper = objectMapper;
        this.repository = repository;
        this.hmacSecret = hmacSecret.getBytes(StandardCharsets.UTF_8);
    }

    public PublishedReportSnapshot capture(WorkSession session,
                                           List<WorkSessionRoadScope> scopes,
                                           List<SegmentCoverage> coverages,
                                           CostCalculation cost,
                                           List<EvidenceMedia> evidence,
                                           Instant publishedAt,
                                           String publishedBy) {
        if (scopes == null || scopes.isEmpty()) {
            throw DomainException.conflict("ROAD_SCOPE_MISSING", "Для публикации отсутствует зафиксированный состав дорог.");
        }
        Map<UUID, SegmentCoverage> byRoad = coverages.stream()
            .collect(Collectors.toMap(item -> item.getRoadSegment().getId(), Function.identity(), (left, right) -> left));
        List<PublishedReportSnapshot.RoadSnapshot> roadSnapshots = scopes.stream()
            .map(scope -> roadSnapshot(scope, byRoad.get(scope.getRoadSegment().getId())))
            .toList();
        Map<UUID, String> frozenRoadNames = scopes.stream()
            .collect(Collectors.toMap(scope -> scope.getRoadSegment().getId(),
                WorkSessionRoadScope::getRoadNameSnapshot, (left, right) -> left));
        double priority = weightedCoverage(scopes, byRoad, PRIORITY_ROADS);
        double residential = weightedCoverage(scopes, byRoad, RESIDENTIAL_ROADS);
        int disputed = (int) roadSnapshots.stream().filter(item -> item.finalStatus() == CoverageStatus.DISPUTED
            || item.finalStatus() == CoverageStatus.PARTIALLY_COVERED).count();
        int covered = (int) roadSnapshots.stream().filter(item -> item.finalStatus() == CoverageStatus.COVERED).count();
        int manualOverrides = (int) roadSnapshots.stream().filter(PublishedReportSnapshot.RoadSnapshot::manualOverride).count();
        Long finalAmount = cost == null ? null : cost.getApprovedAmountKopecks() == null
            ? cost.getCalculatedAmountKopecks() : cost.getApprovedAmountKopecks();
        Long perHome = finalAmount == null || session.getSettlement().getHomesCount() == null
            || session.getSettlement().getHomesCount() <= 0 ? null
            : BigDecimal.valueOf(finalAmount)
                .divide(BigDecimal.valueOf(session.getSettlement().getHomesCount()), 0, RoundingMode.HALF_UP)
                .longValueExact();

        var settlement = session.getSettlement();
        return new PublishedReportSnapshot(
            CURRENT_VERSION, publishedAt, publishedBy,
            new PublishedReportSnapshot.SettlementSnapshot(
                settlement.getId(), settlement.getName(), settlement.getAddressText(), settlement.getRegion(),
                settlement.getCityOrDistrict(), settlement.getTimezone(), settlement.getMapCenterLat(),
                settlement.getMapCenterLon(), settlement.getMapZoom(), settlement.getPublicSlug(), settlement.getHomesCount(),
                settlement.getGpsRetentionDays(), settlement.getReportRetentionDays(), settlement.getEvidenceRetentionHours()),
            new PublishedReportSnapshot.SessionSnapshot(
                session.getId(), session.getStatus(), session.getSessionMode(), session.getReason(), weatherSnapshot(session),
                session.getCleaningPlan() == null ? null : session.getCleaningPlan().getId(),
                snapshotValue(session.getCleaningPlanNameSnapshot(),
                    session.getCleaningPlan() == null ? null : session.getCleaningPlan().getName()),
                snapshotValue(session.getCleaningPlanDescriptionSnapshot(),
                    session.getCleaningPlan() == null ? null : session.getCleaningPlan().getDescription()),
                session.getContractor() == null ? null : session.getContractor().getId(),
                snapshotValue(session.getContractorNameSnapshot(),
                    session.getContractor() == null ? null : session.getContractor().getName()),
                session.getVehicle() == null ? null : session.getVehicle().getId(),
                snapshotValue(session.getVehicleNameSnapshot(),
                    session.getVehicle() == null ? null : session.getVehicle().getName()),
                snapshotValue(session.getVehiclePlateSnapshot(),
                    session.getVehicle() == null ? null : session.getVehicle().getPlateNumber()),
                session.getDriverName(), session.getStartedAt(), session.getEndedAt(), session.getPausedSeconds(),
                session.getPlannedComment(), session.getDriverComment(), session.getAdminComment(), session.getPublicComment(),
                session.getCreatedByUsername(), session.getDriverConsentAcceptedAt(), session.getDriverConsentName(),
                session.getDriverConsentTextVersion()),
            cost == null ? null : new PublishedReportSnapshot.CostSnapshot(
                cost.getTotalMinutes(), cost.getActiveMovementMinutes(), cost.getStoppedMinutes(), cost.getBillableMinutes(),
                cost.getHourlyRateKopecks(), cost.getMinBillableMinutes(), cost.getBillingMode(), cost.getFixedFeeKopecks(),
                cost.getRoundingMinutes(), cost.getCalculatedAmountKopecks(), cost.getContractorClaimedAmountKopecks(),
                cost.getApprovedAmountKopecks(), cost.getApprovalStatus().name(), cost.getAdjustmentReason(), cost.getComment(),
                cost.getNightMinutes(), cost.getNightRateMultiplierBps(),
                cost.getClaimStatus() == null ? null : cost.getClaimStatus().name(), cost.getContractorClaimedAt(),
                cost.getContractorClaimedBy(), cost.getApprovalDeltaKopecks(), cost.getFirstApprovedBy(),
                cost.getFirstApprovedAt(), cost.isSecondApprovalRequired(), cost.getSecondApprovedBy(), cost.getSecondApprovedAt()),
            new PublishedReportSnapshot.MetricsSnapshot(priority, residential, scopes.size(), covered, disputed, manualOverrides, perHome),
            roadSnapshots,
            evidenceSnapshots(evidence, frozenRoadNames));
    }

    public List<PublishedReportSnapshot.EvidenceSnapshot> evidenceSnapshots(
        List<EvidenceMedia> evidence,
        List<PublishedReportSnapshot.RoadSnapshot> frozenRoads
    ) {
        Map<UUID, String> frozenRoadNames = frozenRoads == null ? Map.of() : frozenRoads.stream()
            .collect(Collectors.toMap(PublishedReportSnapshot.RoadSnapshot::id,
                PublishedReportSnapshot.RoadSnapshot::name, (left, right) -> left));
        return evidenceSnapshots(evidence, frozenRoadNames);
    }

    private List<PublishedReportSnapshot.EvidenceSnapshot> evidenceSnapshots(
        List<EvidenceMedia> evidence,
        Map<UUID, String> frozenRoadNames
    ) {
        if (evidence == null || evidence.isEmpty()) return List.of();
        return evidence.stream().map(item -> {
            UUID roadId = item.getRoadSegment() == null ? null : item.getRoadSegment().getId();
            String frozenRoadName = roadId == null ? null : frozenRoadNames.get(roadId);
            if (roadId != null && frozenRoadName == null) {
                throw DomainException.conflict("EVIDENCE_ROAD_OUT_OF_FROZEN_SCOPE",
                    "Материал фиксации привязан к дороге, которая не входила в замороженный состав выезда.");
            }
            return new PublishedReportSnapshot.EvidenceSnapshot(
                item.getId(), roadId, frozenRoadName,
                item.getMediaType(), item.getCaptureSource(), item.getCapturedAt(), item.getDurationSeconds(),
                item.getMimeType(), item.getSizeBytes(), item.getSha256(), item.getExpiresAt());
        }).toList();
    }

    public ReportSnapshotDocument createDocument(WorkSession session,
                                                 PublishedReportSnapshot snapshot,
                                                 int revision,
                                                 ReportSnapshotDocument previous,
                                                 String correctionReason) {
        try {
            String json = objectMapper.writeValueAsString(snapshot);
            ReportSnapshotDocument document = new ReportSnapshotDocument();
            document.setWorkSession(session);
            document.setRevision(revision);
            document.setSchemaVersion(snapshot.version());
            document.setSnapshotJson(json);
            document.setSnapshotSha256(sha256(json));
            document.setSnapshotHmacSha256(hmacSha256(json));
            document.setGeneratedAt(Instant.now());
            document.setPublishedAt(snapshot.publishedAt());
            document.setPublishedBy(snapshot.publishedBy());
            document.setPreviousSnapshot(previous);
            document.setCorrectionReason(correctionReason);
            return repository.save(document);
        } catch (JsonProcessingException exception) {
            throw DomainException.internal("REPORT_SNAPSHOT_WRITE_FAILED",
                "Не удалось сформировать подписанный снимок отчёта.", exception);
        }
    }

    public void attach(Report report, ReportSnapshotDocument document) {
        report.setReportSnapshot(document);
        // Legacy checksum columns remain for old clients, but the large JSON exists only once in report_snapshots.
        report.setSnapshotJson(null);
        report.setSnapshotSha256(document.getSnapshotSha256());
        report.setSnapshotVersion(document.getSchemaVersion());
        report.setPublishedBy(document.getPublishedBy());
    }

    /** Compatibility method for old callers; new code should create one shared document and attach it to all report types. */
    public void write(Report report, PublishedReportSnapshot snapshot) {
        ReportSnapshotDocument document = createDocument(report.getWorkSession(), snapshot, report.getRevision(), null, null);
        attach(report, document);
    }

    public Optional<PublishedReportSnapshot> read(Report report) {
        if (report == null) return Optional.empty();
        if (report.getReportSnapshot() != null) {
            ReportSnapshotDocument document = report.getReportSnapshot();
            PublishedReportSnapshot snapshot = read(document).orElseThrow(() -> scopeMismatch(
                "Связанный подписанный снимок отчёта отсутствует."));
            validateReportLink(report, document);
            return Optional.of(snapshot);
        }
        if (report.getSnapshotJson() == null || report.getSnapshotJson().isBlank()) return Optional.empty();
        Optional<PublishedReportSnapshot> legacy = deserializeAndVerify(
            report.getSnapshotJson(), report.getSnapshotSha256(), null);
        legacy.ifPresent(snapshot -> validateSnapshotSession(
            snapshot, report.getWorkSession(), "Legacy-снимок связан с другим выездом или посёлком."));
        return legacy;
    }

    public Optional<PublishedReportSnapshot> read(ReportSnapshotDocument document) {
        if (document == null) return Optional.empty();
        Optional<PublishedReportSnapshot> snapshot = deserializeAndVerify(
            document.getSnapshotJson(), document.getSnapshotSha256(), document.getSnapshotHmacSha256());
        snapshot.ifPresent(value -> validateDocumentScope(document, value));
        return snapshot;
    }

    private void validateReportLink(Report report, ReportSnapshotDocument document) {
        WorkSession reportSession = report.getWorkSession();
        WorkSession documentSession = document.getWorkSession();
        if (reportSession == null || documentSession == null
            || reportSession.getId() == null || !Objects.equals(reportSession.getId(), documentSession.getId())
            || report.getRevision() != document.getRevision()
            || (report.getSnapshotVersion() != null && report.getSnapshotVersion() != document.getSchemaVersion())
            || (report.getSnapshotSha256() != null
                && !Objects.equals(report.getSnapshotSha256(), document.getSnapshotSha256()))) {
            throw scopeMismatch("Отчёт связан с подписанным снимком другого выезда или ревизии.");
        }
    }

    private void validateDocumentScope(ReportSnapshotDocument document, PublishedReportSnapshot snapshot) {
        WorkSession session = document.getWorkSession();
        validateSnapshotSession(snapshot, session,
            "Подписанный снимок содержит другой выезд или посёлок.");
        if (document.getRevision() <= 0
            || snapshot.version() != document.getSchemaVersion()
            || !Objects.equals(snapshot.publishedAt(), document.getPublishedAt())
            || !Objects.equals(snapshot.publishedBy(), document.getPublishedBy())) {
            throw scopeMismatch("Метаданные подписанного снимка не совпадают с его JSON-документом.");
        }
        ReportSnapshotDocument previous = document.getPreviousSnapshot();
        if (document.getRevision() == 1 && previous != null) {
            throw scopeMismatch("Первая ревизия снимка не может ссылаться на предыдущую.");
        }
        // A first shared snapshot may bridge an old legacy per-report snapshot,
        // therefore revision > 1 is allowed without previousSnapshot. Once a shared
        // predecessor exists, the chain must be consecutive and stay in one session.
        if (document.getRevision() > 1 && previous != null
            && (previous.getWorkSession() == null
                || !Objects.equals(previous.getWorkSession().getId(), session.getId())
                || previous.getRevision() != document.getRevision() - 1)) {
            throw scopeMismatch("Цепочка ревизий подписанного снимка повреждена.");
        }
    }

    private void validateSnapshotSession(PublishedReportSnapshot snapshot, WorkSession session, String message) {
        if (snapshot == null || snapshot.session() == null || snapshot.settlement() == null
            || session == null || session.getId() == null || session.getSettlement() == null
            || session.getSettlement().getId() == null
            || !Objects.equals(snapshot.session().id(), session.getId())
            || !Objects.equals(snapshot.settlement().id(), session.getSettlement().getId())) {
            throw scopeMismatch(message);
        }
    }

    private DomainException scopeMismatch(String message) {
        return DomainException.internal("REPORT_SNAPSHOT_SCOPE_MISMATCH", message, null);
    }

    private Optional<PublishedReportSnapshot> deserializeAndVerify(String json, String expectedSha, String expectedHmac) {
        try {
            String actual = sha256(json);
            if (expectedSha != null && !secureHexEquals(expectedSha, actual)) {
                throw DomainException.internal("REPORT_SNAPSHOT_HASH_MISMATCH",
                    "Контрольная сумма опубликованного отчёта не совпадает.", null);
            }
            if (expectedHmac != null && !secureHexEquals(expectedHmac, hmacSha256(json))) {
                throw DomainException.internal("REPORT_SNAPSHOT_SIGNATURE_MISMATCH",
                    "HMAC-подпись опубликованного отчёта не совпадает.", null);
            }
            return Optional.of(objectMapper.readValue(json, PublishedReportSnapshot.class));
        } catch (JsonProcessingException exception) {
            throw DomainException.internal("REPORT_SNAPSHOT_READ_FAILED",
                "Не удалось прочитать снимок опубликованного отчёта.", exception);
        }
    }

    private PublishedReportSnapshot.WeatherSnapshot weatherSnapshot(WorkSession session) {
        var weather = session.getWeatherEvent();
        if (weather == null) return null;
        return new PublishedReportSnapshot.WeatherSnapshot(
            weather.getId(), weather.getType(), weather.getSource(), weather.getStartedAt(), weather.getEndedAt(),
            weather.getForecastText(), weather.getFactText(), weather.getSnowDepthCm(), weather.getPrecipitationMm(),
            weather.getTemperatureC(), weather.getWindMps(), weather.getComment());
    }

    private PublishedReportSnapshot.RoadSnapshot roadSnapshot(WorkSessionRoadScope scope, SegmentCoverage coverage) {
        CoverageStatus finalStatus = coverage == null ? CoverageStatus.NOT_COVERED : finalStatus(coverage);
        CoverageStatus automaticStatus = coverage == null || coverage.getAutomaticStatus() == null
            ? CoverageStatus.NOT_COVERED : coverage.getAutomaticStatus();
        double automaticPercent = coverage == null ? 0 : coverage.getAutomaticCoveragePercent();
        double automaticEvidence = coverage == null ? 0 : coverage.getAutomaticEvidenceScore();
        double finalPercent = finalCoveragePercent(coverage);
        PublicRoadStatus publicStatus;
        if (!scope.isWinterActiveSnapshot() || scope.getPrioritySnapshot() == RoadPriority.DO_NOT_CLEAN
            || finalStatus == CoverageStatus.IGNORED) {
            publicStatus = PublicRoadStatus.NOT_IN_SCOPE;
        } else {
            publicStatus = switch (finalStatus) {
                case COVERED -> PublicRoadStatus.LIKELY_CLEANED;
                case PARTIALLY_COVERED, DISPUTED -> PublicRoadStatus.DISPUTED;
                case UNREACHABLE -> PublicRoadStatus.BLOCKED;
                case NOT_COVERED -> PublicRoadStatus.NOT_CLEANED;
                case IGNORED -> PublicRoadStatus.NOT_IN_SCOPE;
            };
        }
        List<PublishedReportSnapshot.CoordinateSnapshot> coordinates = Arrays.stream(scope.getGeometrySnapshot().getCoordinates())
            .map(this::coordinate).toList();
        return new PublishedReportSnapshot.RoadSnapshot(
            scope.getRoadSegment().getId(), scope.getRoadNameSnapshot(), coordinates, scope.getLengthSnapshot(),
            scope.getPrioritySnapshot(), scope.isWinterActiveSnapshot(), scope.getPlanOrder(), scope.getPlanRequiredSnapshot(),
            scope.getTargetLevel(), scope.getPlanNotesSnapshot(), publicStatus, finalStatus, finalPercent,
            automaticEvidence, coverage != null && coverage.isManualOverride(),
            coverage == null || coverage.getCoverageMethod() == null ? "GPS_PROXIMITY" : coverage.getCoverageMethod().name(),
            coverage == null ? "GPS-данных по участку нет" : coverage.getConfidenceReason(),
            coverage == null ? 0 : coverage.getMatchedDistanceMeters(),
            coverage == null ? 0 : coverage.getMatchedDurationSeconds(),
            coverage == null ? 0 : coverage.getLowAccuracyPointsCount(),
            coverage == null ? 0 : coverage.getGpsGapCount(),
            automaticStatus, automaticPercent, automaticEvidence, finalStatus,
            coverage == null || coverage.getDecisionSource() == null ? "AUTOMATIC" : coverage.getDecisionSource().name(),
            coverage == null ? null : coverage.getOverrideReason(),
            coverage == null ? null : coverage.getOverrideBy(),
            coverage == null ? null : coverage.getOverrideAt(),
            coverage == null ? 0 : coverage.getTrustedPointsCount(),
            coverage == null ? 0 : coverage.getWeakPointsCount());
    }

    private String snapshotValue(String frozen, String legacyFallback) {
        return frozen != null ? frozen : legacyFallback;
    }

    private CoverageStatus finalStatus(SegmentCoverage coverage) {
        if (coverage == null) return CoverageStatus.NOT_COVERED;
        return coverage.getFinalStatus() == null ? coverage.getCoverageStatus() : coverage.getFinalStatus();
    }

    private double finalCoveragePercent(SegmentCoverage coverage) {
        if (coverage == null) return 0;
        double automatic = coverage.getAutomaticCoveragePercent();
        if (!coverage.isManualOverride()) return automatic;
        return switch (finalStatus(coverage)) {
            case COVERED -> 100;
            case PARTIALLY_COVERED, DISPUTED -> automatic;
            case NOT_COVERED, UNREACHABLE, IGNORED -> 0;
        };
    }

    private PublishedReportSnapshot.CoordinateSnapshot coordinate(Coordinate coordinate) {
        return new PublishedReportSnapshot.CoordinateSnapshot(coordinate.getY(), coordinate.getX());
    }

    private double weightedCoverage(List<WorkSessionRoadScope> scopes, Map<UUID, SegmentCoverage> byRoad,
                                    EnumSet<RoadPriority> priorities) {
        double total = scopes.stream().filter(scope -> scope.isWinterActiveSnapshot()
                && priorities.contains(scope.getPrioritySnapshot()))
            .mapToDouble(WorkSessionRoadScope::getLengthSnapshot).sum();
        if (total <= 0) return 0;
        double covered = scopes.stream().filter(scope -> scope.isWinterActiveSnapshot()
                && priorities.contains(scope.getPrioritySnapshot()))
            .mapToDouble(scope -> scope.getLengthSnapshot() * Optional.ofNullable(byRoad.get(scope.getRoadSegment().getId()))
                .map(this::finalCoveragePercent).orElse(0.0) / 100.0).sum();
        return Math.round(covered / total * 1000.0) / 10.0;
    }

    private boolean secureHexEquals(String expected, String actual) {
        if (expected == null || actual == null) return false;
        return MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.US_ASCII),
            actual.getBytes(StandardCharsets.US_ASCII));
    }

    private String hmacSha256(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacSecret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw DomainException.internal("REPORT_HMAC_UNAVAILABLE",
                "Не удалось подписать снимок отчёта.", exception);
        }
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw DomainException.internal("SHA256_UNAVAILABLE", "Не удалось вычислить контрольную сумму отчёта.", exception);
        }
    }
}
