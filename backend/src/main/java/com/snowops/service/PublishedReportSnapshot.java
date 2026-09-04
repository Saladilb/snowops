package com.snowops.service;

import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.EvidenceCaptureSource;
import com.snowops.common.DomainEnums.EvidenceMediaType;
import com.snowops.common.DomainEnums.CoverageStatus;
import com.snowops.common.DomainEnums.PublicRoadStatus;
import com.snowops.common.DomainEnums.RoadPriority;
import com.snowops.common.DomainEnums.TargetLevel;
import com.snowops.common.DomainEnums.WeatherEventType;
import com.snowops.common.DomainEnums.WeatherSource;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainEnums.WorkSessionMode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Immutable business snapshot produced at publication time. Public, printable,
 * contractor and administrative reports must be rendered from this object,
 * never rebuilt from mutable live rows.
 */
public record PublishedReportSnapshot(
    int version,
    Instant publishedAt,
    String publishedBy,
    SettlementSnapshot settlement,
    SessionSnapshot session,
    CostSnapshot cost,
    MetricsSnapshot metrics,
    List<RoadSnapshot> roads,
    List<EvidenceSnapshot> evidence
) {
    public record SettlementSnapshot(
        UUID id,
        String name,
        String addressText,
        String region,
        String cityOrDistrict,
        String timezone,
        double mapCenterLat,
        double mapCenterLon,
        int mapZoom,
        String publicSlug,
        Integer homesCount,
        int gpsRetentionDays,
        int reportRetentionDays,
        int evidenceRetentionHours
    ) {}

    public record WeatherSnapshot(
        UUID id,
        WeatherEventType type,
        WeatherSource source,
        Instant startedAt,
        Instant endedAt,
        String forecastText,
        String factText,
        Double snowDepthCm,
        Double precipitationMm,
        Double temperatureC,
        Double windMps,
        String comment
    ) {}

    public record SessionSnapshot(
        UUID id,
        WorkSessionStatus status,
        WorkSessionMode sessionMode,
        String reason,
        WeatherSnapshot weather,
        UUID cleaningPlanId,
        String cleaningPlanName,
        String cleaningPlanDescription,
        UUID contractorId,
        String contractorName,
        UUID vehicleId,
        String vehicleName,
        String vehiclePlateNumber,
        String driverName,
        Instant startedAt,
        Instant endedAt,
        long pausedSeconds,
        String plannedComment,
        String driverComment,
        String adminComment,
        String publicComment,
        String createdByUsername,
        Instant driverConsentAcceptedAt,
        String driverConsentName,
        String driverConsentTextVersion
    ) {}

    public record CostSnapshot(
        long totalMinutes,
        long activeMovementMinutes,
        long stoppedMinutes,
        long billableMinutes,
        long hourlyRateKopecks,
        int minBillableMinutes,
        BillingMode billingMode,
        long fixedFeeKopecks,
        int roundingMinutes,
        long calculatedAmountKopecks,
        Long contractorClaimedAmountKopecks,
        Long approvedAmountKopecks,
        String approvalStatus,
        String adjustmentReason,
        String comment,
        long nightMinutes,
        int nightRateMultiplierBps,
        String claimStatus,
        Instant contractorClaimedAt,
        String contractorClaimedBy,
        Long approvalDeltaKopecks,
        String firstApprovedBy,
        Instant firstApprovedAt,
        boolean secondApprovalRequired,
        String secondApprovedBy,
        Instant secondApprovedAt
    ) {}

    public record MetricsSnapshot(
        double priorityCoveragePercent,
        double residentialCoveragePercent,
        int totalSegments,
        int coveredSegments,
        int disputedSegments,
        int manualOverrideSegments,
        Long costPerHomeKopecks
    ) {}

    public record RoadSnapshot(
        UUID id,
        String name,
        List<CoordinateSnapshot> coordinates,
        double lengthMeters,
        RoadPriority priority,
        boolean winterActive,
        Integer planOrderIndex,
        Boolean planRequired,
        TargetLevel planTargetLevel,
        String planNotes,
        PublicRoadStatus publicStatus,
        CoverageStatus coverageStatus,
        double coveragePercent,
        double evidenceScore,
        boolean manualOverride,
        String coverageMethod,
        String confidenceReason,
        double matchedDistanceMeters,
        long matchedDurationSeconds,
        int lowAccuracyPointsCount,
        int gpsGapCount,
        CoverageStatus automaticStatus,
        double automaticCoveragePercent,
        double automaticEvidenceScore,
        CoverageStatus finalStatus,
        String decisionSource,
        String overrideReason,
        String overrideBy,
        Instant overrideAt,
        int trustedPointsCount,
        int weakPointsCount
    ) {}


    public record EvidenceSnapshot(
        UUID id,
        UUID roadSegmentId,
        String roadSegmentName,
        EvidenceMediaType mediaType,
        EvidenceCaptureSource captureSource,
        Instant capturedAt,
        Integer durationSeconds,
        String mimeType,
        long sizeBytes,
        String sha256,
        Instant expiresAt
    ) {}

    public record CoordinateSnapshot(double lat, double lon) {}
}
