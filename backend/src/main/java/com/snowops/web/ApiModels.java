package com.snowops.web;

import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.CoverageStatus;
import com.snowops.common.DomainEnums.GpsPointSource;
import com.snowops.common.DomainEnums.EvidenceMediaType;
import com.snowops.common.DomainEnums.EvidenceStatus;
import com.snowops.common.DomainEnums.GpsSourceType;
import com.snowops.common.DomainEnums.GpsHealthStatus;
import com.snowops.common.DomainEnums.PublicRoadStatus;
import com.snowops.web.ResidentIssueApiModels.ResidentIssueSummary;
import com.snowops.web.ResidentIssueApiModels.ResidentIssueView;
import com.snowops.common.DomainEnums.ProductMode;
import com.snowops.common.DomainEnums.PublicVisibilityProfile;
import com.snowops.common.DomainEnums.ResidentIssueIntakeMode;
import com.snowops.common.DomainEnums.ContractorFinancialStatus;
import com.snowops.common.DomainEnums.ReportStatus;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.common.DomainEnums.RoadPriority;
import com.snowops.common.DomainEnums.VehicleType;
import com.snowops.common.DomainEnums.WeatherEventType;
import com.snowops.common.DomainEnums.WeatherSource;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.common.DomainEnums.UserRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ApiModels {
    private ApiModels() {
    }

    public record LoginRequest(@NotBlank @Size(max = 120) String username, @NotBlank @Size(max = 256) String password) {
    }

    public record UserView(String username, List<String> roles, List<UserMembershipView> memberships) {
    }

    public record UserMembershipView(
        UUID id,
        UUID organizationId,
        UUID settlementId,
        UUID contractorId,
        UserRole role,
        boolean active
    ) {
    }

    public record CsrfView(String token) {
    }

    public record CoordinateDto(
        @DecimalMin("-90") @DecimalMax("90") double lat,
        @DecimalMin("-180") @DecimalMax("180") double lon
    ) {
    }

    public record SettlementRequest(
        UUID organizationId,
        @NotBlank @Size(max = 255) String name,
        @Size(max = 500) String addressText,
        @Size(max = 255) String region,
        @Size(max = 255) String cityOrDistrict,
        @NotBlank String timezone,
        @DecimalMin("-90") @DecimalMax("90") double mapCenterLat,
        @DecimalMin("-180") @DecimalMax("180") double mapCenterLon,
        @Min(1) @Max(20) int mapZoom,
        @NotBlank @Size(max = 120) @Pattern(regexp = "[a-z0-9](?:[a-z0-9-]{0,118}[a-z0-9])?", message = "используйте строчные латинские буквы, цифры и дефис") String publicSlug,
        boolean publicEnabled,
        ProductMode productMode,
        PublicVisibilityProfile publicVisibilityProfile,
        Boolean publicCompactDefault,
        ResidentIssueIntakeMode residentIssueIntakeMode,
        Boolean residentIssuePhotoEnabled,
        @Min(1) Integer homesCount,
        @Min(1) @Max(3650) Integer gpsRetentionDays,
        @Min(30) @Max(3650) Integer reportRetentionDays,
        @Min(1) @Max(720) Integer evidenceRetentionHours,
        @Min(0) Long expectedVersion
    ) {
    }

    public record SettlementView(
        UUID id,
        UUID organizationId,
        String name,
        String addressText,
        String region,
        String cityOrDistrict,
        String timezone,
        double mapCenterLat,
        double mapCenterLon,
        int mapZoom,
        String publicSlug,
        boolean publicEnabled,
        ProductMode productMode,
        PublicVisibilityProfile publicVisibilityProfile,
        boolean publicCompactDefault,
        ResidentIssueIntakeMode residentIssueIntakeMode,
        boolean residentIssuePhotoEnabled,
        Integer homesCount,
        int gpsRetentionDays,
        int reportRetentionDays,
        int evidenceRetentionHours,
        long roadSegmentsCount,
        long workSessionsCount,
        long version
    ) {
    }

    public record RoadSegmentRequest(
        @NotBlank @Size(max = 255) String name,
        @NotEmpty @Size(min = 2, max = 500) List<@Valid CoordinateDto> coordinates,
        @NotNull RoadPriority priority,
        boolean winterActive,
        @Size(max = 1000) String notes
    ) {
    }

    public record RoadSegmentView(
        UUID id,
        String name,
        List<CoordinateDto> coordinates,
        double lengthMeters,
        RoadPriority priority,
        boolean winterActive,
        String notes,
        PublicRoadStatus publicStatus,
        Double coveragePercent,
        Double evidenceScore
    ) {
    }

    public record ContractorRequest(
        @NotBlank @Size(max = 255) String name,
        @Size(max = 255) String contactName,
        @Size(max = 64) String phone,
        @Size(max = 1000) String notes,
        @Min(0) @Max(1_000_000_000L) long defaultHourlyRateRub,
        @Min(0) @Max(10080) int minBillableMinutes
    ) {
    }

    public record ContractorView(
        UUID id,
        String name,
        String contactName,
        String phone,
        String notes,
        BigDecimal defaultHourlyRateRub,
        int minBillableMinutes
    ) {
    }

    public record VehicleRequest(
        UUID contractorId,
        @NotBlank @Size(max = 255) String name,
        @NotNull VehicleType type,
        @Size(max = 32) String plateNumber,
        @NotNull GpsSourceType gpsSourceType,
        @Size(max = 1000) String notes
    ) {
    }

    public record VehicleView(
        UUID id,
        UUID contractorId,
        String name,
        VehicleType type,
        String plateNumber,
        GpsSourceType gpsSourceType,
        boolean active
    ) {
    }

    public record WeatherEventRequest(
        @NotNull WeatherEventType type,
        WeatherSource source,
        @NotNull Instant startedAt,
        Instant endedAt,
        @Size(max = 2000) String forecastText,
        @Size(max = 2000) String factText,
        @DecimalMin("0") Double snowDepthCm,
        @DecimalMin("0") Double precipitationMm,
        @DecimalMin("-100") @DecimalMax("100") Double temperatureC,
        @DecimalMin("0") Double windMps,
        @Size(max = 2000) String comment
    ) {
    }

    public record WeatherEventView(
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
    ) {
    }

    public record OsmPreviewRequest(
        @Min(100) @Max(10000) int radiusMeters
    ) {
    }

    public record OsmCoordinate(double lon, double lat) {
    }

    public record OsmRoadCandidate(
        long osmWayId,
        String name,
        String highway,
        double lengthMeters,
        List<OsmCoordinate> coordinates
    ) {
    }

    public record OsmRoadPreview(
        int radiusMeters,
        int candidateCount,
        boolean truncated,
        List<OsmRoadCandidate> candidates
    ) {
    }

    public record CleaningPlanRequest(
        @NotBlank @Size(max = 255) String name,
        @Size(max = 2000) String description,
        boolean active,
        @NotEmpty List<UUID> roadSegmentIds
    ) {
    }

    public record CleaningPlanView(
        UUID id,
        String name,
        String description,
        boolean active,
        int segmentsCount,
        List<UUID> roadSegmentIds
    ) {
    }

    public record WorkSessionRequest(
        @NotNull UUID settlementId,
        UUID operationId,
        UUID correctiveParentSessionId,
        UUID weatherEventId,
        UUID cleaningPlanId,
        UUID contractorId,
        UUID vehicleId,
        @Size(max = 255) String driverName,
        @NotBlank @Size(max = 1000) String reason,
        WorkSessionMode sessionMode,
        @Min(0) @Max(1_000_000_000L) long hourlyRateRub,
        @Min(0) @Max(10080) int minBillableMinutes,
        BillingMode billingMode,
        @Min(0) @Max(1_000_000_000L) Long fixedFeeRub,
        @Min(0) @Max(1440) Integer roundingMinutes,
        @Min(10000) @Max(100000) Integer nightRateMultiplierBps,
        @Size(max = 2000) String plannedComment,
        @Size(max = 2000) String publicComment,
        Boolean mediaCaptureEnabled,
        @Min(30) @Max(120) Integer photoIntervalSeconds,
        Boolean videoCaptureEnabled,
        @Min(5) @Max(30) Integer videoClipSeconds,
        @Min(30) @Max(300) Integer videoIntervalSeconds
    ) {
    }

    public record SessionReviewRequest(
        @Size(max = 2000) String adminComment,
        @Size(max = 2000) String publicComment,
        @Min(0) @Max(1_000_000_000L) Long contractorClaimedAmountRub,
        @Min(0) @Max(1_000_000_000L) Long approvedAmountRub,
        ApprovalStatus approvalStatus,
        @Size(max = 2000) String adjustmentReason,
        Boolean forceCloseDriverInput,
        @Size(max = 1000) String driverInputCloseReason,
        @NotNull @Min(0) Long expectedVersion
    ) {
    }

    public record AdminStartRequest(@Size(max = 1000) String forceReason) {
    }

    public record CoverageOverrideRequest(
        @NotNull CoverageStatus status,
        @Size(max = 1000) String notes,
        @NotNull @Min(0) Long expectedVersion
    ) {
    }

    public record GpsPointInput(
        @NotNull Instant recordedAt,
        @DecimalMin("-90") @DecimalMax("90") double lat,
        @DecimalMin("-180") @DecimalMax("180") double lon,
        @DecimalMin("0") Double accuracyM,
        @DecimalMin("0") Double speedMps,
        @DecimalMin("0") @DecimalMax("360") Double headingDeg,
        @DecimalMin("0") @DecimalMax("1") Double batteryLevel,
        GpsPointSource source,
        @Size(min = 3, max = 255) String deviceId,
        @Min(0) Long sequenceNumber,
        @Size(max = 512) String signature
    ) {
    }

    public record GpsBatchRequest(
        @NotEmpty @Size(max = 200) List<@Valid GpsPointInput> points,
        @NotBlank @Pattern(regexp = "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$") String clientBatchId,
        @NotBlank @Pattern(regexp = "^[0-9a-f]{64}$") String payloadSha256
    ) {
    }

    public record GpsBatchResult(
        int total,
        int accepted,
        int suspicious,
        int rejected,
        boolean coverageRecalculationQueued,
        List<String> reasons,
        UUID receiptId,
        String clientBatchId,
        String payloadSha256,
        boolean duplicate
    ) {
    }

    public record DriverSyncStatusRequest(
        @Min(0) @Max(25000) int pendingGpsCount,
        @Min(0) @Max(120) int pendingMediaCount,
        Instant lastLocalGpsAt,
        boolean finalSync
    ) {
    }

    public record DriverHeartbeatView(
        WorkSessionStatus status,
        GpsHealthStatus gpsHealth,
        Instant lastGpsAt,
        Instant endedAt
    ) {
    }

    public record GpsPointView(
        Instant recordedAt,
        double lat,
        double lon,
        Double accuracyM,
        Double speedMps
    ) {
    }

    public record CoverageView(
        UUID roadSegmentId,
        String roadName,
        RoadPriority priority,
        CoverageStatus status,
        double coveragePercent,
        int gpsPointsCount,
        double evidenceScore,
        Instant firstSeenAt,
        Instant lastSeenAt,
        String notes,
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
        int passCount,
        double longestContinuousPassMeters,
        int ambiguousPointsCount,
        int suspiciousPointsCount,
        int trustedPointsCount,
        int weakPointsCount,
        long version
    ) {
    }

    public record CostView(
        long totalMinutes,
        long activeMovementMinutes,
        long stoppedMinutes,
        long billableMinutes,
        BigDecimal hourlyRateRub,
        int minBillableMinutes,
        BillingMode billingMode,
        BigDecimal fixedFeeRub,
        int roundingMinutes,
        BigDecimal calculatedAmountRub,
        BigDecimal contractorClaimedAmountRub,
        BigDecimal approvedAmountRub,
        ApprovalStatus approvalStatus,
        String adjustmentReason,
        String disclaimer,
        long nightMinutes,
        int nightRateMultiplierBps,
        String claimStatus,
        Instant contractorClaimedAt,
        String contractorClaimedBy,
        BigDecimal approvalDeltaRub,
        String firstApprovedBy,
        Instant firstApprovedAt,
        boolean secondApprovalRequired,
        String secondApprovedBy,
        Instant secondApprovedAt,
        BigDecimal approvalScopeExposureRub,
        BigDecimal approvalThresholdRub,
        boolean splitGuardTriggered
    ) {
    }

    public record AuditEventView(
        UUID id,
        AuditEventType eventType,
        String actor,
        String actorRole,
        String details,
        Instant createdAt
    ) {
    }

    public record ReportView(
        UUID id,
        ReportType type,
        ReportStatus status,
        String title,
        String summary,
        String publicUrl,
        Instant generatedAt,
        Instant publishedAt,
        String snapshotSha256,
        Integer snapshotVersion,
        String publishedBy,
        int revision,
        UUID supersedesReportId,
        UUID replacedByReportId,
        String correctionReason,
        Instant revokedAt,
        String revokedBy,
        String snapshotHmacSha256
    ) {
    }

    public record QualityWarning(
        String code,
        String severity,
        String message
    ) {
    }

    public record WorkSessionView(
        UUID id,
        UUID settlementId,
        String settlementName,
        UUID operationId,
        String operationReason,
        UUID correctiveParentSessionId,
        String settlementTimezone,
        UUID weatherEventId,
        WeatherEventType weatherEventType,
        UUID cleaningPlanId,
        String cleaningPlanName,
        UUID contractorId,
        String contractorName,
        UUID vehicleId,
        String vehicleName,
        String driverName,
        WorkSessionStatus status,
        WorkSessionMode sessionMode,
        String reason,
        Instant startedAt,
        Instant endedAt,
        Instant driverInputDeadlineAt,
        Instant driverSyncReportedAt,
        Instant driverSyncConfirmedAt,
        Instant driverInputClosedAt,
        String driverInputClosedBy,
        String driverInputCloseReason,
        int driverPendingGpsCount,
        int driverPendingMediaCount,
        Instant driverLastLocalGpsAt,
        BigDecimal hourlyRateRub,
        int minBillableMinutes,
        BillingMode billingMode,
        BigDecimal fixedFeeRub,
        int roundingMinutes,
        String plannedComment,
        String driverComment,
        String adminComment,
        String publicComment,
        Instant createdAt,
        String driverPath,
        Instant driverTokenIssuedAt,
        Instant driverTokenExpiresAt,
        Instant driverTokenRevokedAt,
        String gpsHealthStatus,
        Instant lastGpsReceivedAt,
        Instant coverageRecalculatedAt,
        List<GpsPointView> track,
        List<CoverageView> coverage,
        CostView cost,
        List<QualityWarning> qualityWarnings,
        List<ReportView> reports,
        boolean canManageActions,
        boolean mediaCaptureEnabled,
        int photoIntervalSeconds,
        boolean videoCaptureEnabled,
        int videoClipSeconds,
        int videoIntervalSeconds,
        List<EvidenceMediaView> evidence,
        List<AuditEventView> auditEvents,
        long version
    ) {
    }

    public record DriverConsentRequest(
        @NotBlank @Size(max = 255) String driverName,
        boolean accepted
    ) {
    }

    public record DriverSessionView(
        UUID id,
        String settlementName,
        String settlementTimezone,
        WorkSessionMode sessionMode,
        String reason,
        String planName,
        String vehicleName,
        WorkSessionStatus status,
        Instant startedAt,
        Instant endedAt,
        Instant driverInputDeadlineAt,
        Instant driverSyncReportedAt,
        Instant driverSyncConfirmedAt,
        Instant driverInputClosedAt,
        String driverInputCloseReason,
        int driverPendingGpsCount,
        int driverPendingMediaCount,
        Instant driverLastLocalGpsAt,
        String plannedComment,
        int gpsPointsReceived,
        GpsHealthStatus gpsHealth,
        Instant lastGpsAt,
        int evidenceReceived,
        boolean mediaCaptureEnabled,
        int photoIntervalSeconds,
        boolean videoCaptureEnabled,
        int videoClipSeconds,
        int videoIntervalSeconds,
        String mediaNotice,
        String privacyNotice,
        Instant driverTokenExpiresAt,
        Instant driverConsentAcceptedAt,
        String driverConsentName,
        String driverConsentTextVersion,
        String driverConsentText,
        String recoverySigningSecret
    ) {
    }

    public record EvidenceModerationRequest(
        @NotNull EvidenceStatus status,
        boolean publicVisible,
        @Size(max = 1000) String moderationNote
    ) {
    }

    public record EvidenceMediaView(
        UUID id,
        UUID workSessionId,
        UUID roadSegmentId,
        String roadSegmentName,
        EvidenceMediaType mediaType,
        EvidenceStatus status,
        Instant capturedAt,
        Double lat,
        Double lon,
        Double accuracyM,
        Integer durationSeconds,
        String mimeType,
        long sizeBytes,
        boolean publicVisible,
        String moderationNote,
        Instant expiresAt,
        String contentUrl
    ) {
    }

    public record PublicMetrics(
        double priorityCoveragePercent,
        double residentialCoveragePercent,
        int disputedSegments,
        BigDecimal calculatedAmountRub,
        BigDecimal approvedAmountRub,
        BigDecimal costPerHomeRub
    ) {
    }

    public record PublicRoadSummary(
        int totalInScope,
        int likelyCleaned,
        int inProgress,
        int pending,
        int attentionRequired,
        int blocked,
        int notInScope,
        String headline,
        String detail
    ) {
    }

    public record PublicShareView(
        String title,
        String text
    ) {
    }

    public record PublicSeasonAdjustment(
        UUID id, String category, BigDecimal amountRub, String reason, String referenceText,
        UUID reversesAdjustmentId, Instant createdAt
    ) {
    }

    public record PublicSeasonSummary(
        UUID seasonBudgetId, LocalDate seasonStart, LocalDate seasonEnd, String snapshotSource,
        boolean historicalDataConfirmed, Integer homesCountSnapshot,
        int publishedSessions, long totalBillableMinutes,
        BigDecimal totalCalculatedAmountRub, BigDecimal totalApprovedAmountRub,
        BigDecimal totalMaterialAmountRub, BigDecimal baseOperationSpendRub,
        BigDecimal seasonAdjustmentRub, BigDecimal totalOperationSpendRub,
        BigDecimal totalCostPerHomeRub, Instant firstPublishedAt, Instant lastPublishedAt,
        List<PublicSeasonAdjustment> adjustments
    ) {
    }

    public record PublicSeasonArchiveItem(
        UUID seasonBudgetId, LocalDate seasonStart, LocalDate seasonEnd, String snapshotSource,
        boolean historicalDataConfirmed, Integer homesCountSnapshot,
        BigDecimal baseOperationSpendRub, BigDecimal seasonAdjustmentRub,
        BigDecimal totalOperationSpendRub, BigDecimal totalCostPerHomeRub,
        List<PublicSeasonAdjustment> adjustments
    ) {
    }

    public record PublicSessionView(
        UUID id,
        WorkSessionStatus status,
        WorkSessionMode sessionMode,
        String reason,
        WeatherEventType weatherEventType,
        Instant startedAt,
        Instant endedAt,
        String publicComment,
        CostView cost,
        PublicMetrics metrics,
        List<EvidenceMediaView> evidence
    ) {
    }

    public record PublicSettlementView(
        SettlementView settlement,
        String winterStatus,
        PublicSessionView currentSession,
        List<RoadSegmentView> roads,
        PublicRoadSummary roadSummary,
        PublicShareView share,
        List<ResidentIssueView> residentIssues,
        ResidentIssueSummary residentIssueSummary,
        boolean residentIssueIntakeOpen,
        String residentIssueIntakeMessage,
        List<PublicSessionView> history,
        PublicSeasonSummary seasonSummary,
        List<PublicSeasonArchiveItem> seasonArchive,
        String dataNotice
    ) {
    }

    public record CreateUserRequest(
        @NotBlank @Size(min = 3, max = 120) String username,
        @NotBlank @Size(min = 12, max = 128) String password,
        @Size(max = 255) String displayName,
        @Email @Size(max = 255) String email
    ) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(min = 12, max = 128) String password) {
    }

    public record OwnPasswordChangeRequest(
        @NotBlank @Size(max = 256) String currentPassword,
        @NotBlank @Size(min = 12, max = 128) String newPassword
    ) {
    }

    public record SetUserActiveRequest(boolean active) {
    }

    public record SetMembershipActiveRequest(boolean active) {
    }

    public record CreateMembershipRequest(
        UUID organizationId,
        UUID settlementId,
        UUID contractorId,
        @NotNull UserRole role
    ) {
    }

    public record UserAdminView(
        UUID id,
        String username,
        String displayName,
        String email,
        boolean active,
        List<UserMembershipView> memberships,
        Instant createdAt
    ) {
    }

    public record ContractorSessionView(
        UUID id,
        UUID settlementId,
        String settlementName,
        UUID operationId,
        String operationReason,
        WorkSessionMode sessionMode,
        String reason,
        String vehicleName,
        WorkSessionStatus status,
        ContractorFinancialStatus financialStatus,
        boolean resultPublished,
        Instant startedAt,
        Instant endedAt,
        CostView cost,
        List<CoverageView> coverage,
        List<ReportView> reports
    ) {
    }


    public record ReportCorrectionRequest(
        @NotBlank @Size(max = 2000) String reason,
        @Size(max = 2000) String adminComment,
        @Size(max = 2000) String publicComment
    ) {
    }

    public record ReportRevokeRequest(@NotBlank @Size(max = 2000) String reason) {
    }

    public record DriverExchangeRequest(@NotBlank @Size(max = 512) String token) {
    }

    public record DriverExchangeView(DriverSessionView session, Instant expiresAt) {
    }

    public record DriverPauseRequest(Instant pausedAt) {
    }

    public record DriverCompleteRequest(@Size(max = 2000) String comment, Instant completedAt) {
    }

    public record CreatedResource<T>(T resource, String message) {
    }
}
