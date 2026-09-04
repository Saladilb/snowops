package com.snowops.web;

import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.FinancialDisputeStatus;
import com.snowops.common.DomainEnums.IncidentType;
import com.snowops.common.DomainEnums.MaterialType;
import com.snowops.common.DomainEnums.SeasonStatus;
import com.snowops.common.DomainEnums.SeasonAdjustmentCategory;
import com.snowops.common.DomainEnums.SeasonAdjustmentStatus;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.web.ApiModels.SettlementView;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Operation, finance and incident API contracts kept separate from the general web contract catalog. */
public final class OperationApiModels {
    private OperationApiModels() {
    }

    public record WorkOperationRequest(
        @NotNull UUID settlementId,
        UUID weatherEventId,
        UUID seasonBudgetId,
        @NotBlank @Size(max = 1000) String reason,
        @Min(0) @Max(10080) Integer responseSlaMinutes,
        @Min(0) @Max(1_000_000_000L) Long plannedBudgetRub
    ) {
    }

    public record WorkOperationView(
        UUID id,
        UUID settlementId,
        String settlementName,
        UUID weatherEventId,
        String status,
        String reason,
        Instant startedAt,
        Instant endedAt,
        Integer responseSlaMinutes,
        Long actualResponseMinutes,
        Boolean slaBreached,
        BigDecimal plannedBudgetRub,
        BigDecimal calculatedAmountRub,
        BigDecimal approvedAmountRub,
        BigDecimal effectiveForecastAmountRub,
        BigDecimal materialAmountRub,
        BigDecimal totalForecastAmountRub,
        int unpricedMaterials,
        int approvedSessions,
        int costedSessions,
        List<UUID> workSessionIds,
        int activeSessions,
        int plannedCorrectiveSessions,
        int completedSessionsAwaitingReview,
        int reviewedSessionsAwaitingPublication,
        int sessionsAwaitingDriverSync,
        int openIncidents,
        int openFinancialDisputes,
        Instant createdAt,
        long version
    ) {
    }

    public record OperationSessionSummaryView(
        UUID id,
        UUID correctiveParentSessionId,
        WorkSessionMode sessionMode,
        WorkSessionStatus status,
        String vehicleName,
        String contractorName,
        String driverName,
        Instant startedAt,
        Instant endedAt,
        BigDecimal calculatedAmountRub,
        BigDecimal approvedAmountRub,
        ApprovalStatus approvalStatus,
        Instant driverInputDeadlineAt,
        Instant driverSyncReportedAt,
        Instant driverSyncConfirmedAt,
        Instant driverInputClosedAt,
        String driverInputCloseReason,
        int driverPendingGpsCount,
        int driverPendingMediaCount
    ) {
    }

    public record OperationWorkspaceView(
        WorkOperationView operation,
        SettlementView settlement,
        List<OperationSessionSummaryView> sessions,
        List<MaterialView> materials,
        List<IncidentView> incidents,
        List<FinancialDisputeView> disputes
    ) {
    }

    public record ContractorRateRequest(
        @NotNull UUID contractorId,
        UUID settlementId,
        @NotNull Instant validFrom,
        Instant validTo,
        @NotNull BillingMode billingMode,
        @Min(0) @Max(1_000_000_000L) long hourlyRateRub,
        @Min(0) @Max(1_000_000_000L) long fixedFeeRub,
        @Min(0) @Max(10080) int minBillableMinutes,
        @Min(0) @Max(1440) int roundingMinutes,
        @Min(1000) @Max(100000) int nightRateMultiplierBps,
        @NotBlank @Size(max = 8) String nightStartsAt,
        @NotBlank @Size(max = 8) String nightEndsAt
    ) {
    }

    public record MaterialRequest(
        UUID workSessionId,
        @NotNull MaterialType materialType,
        @NotNull @DecimalMin("0.001") @DecimalMax("1000000000.000") @Digits(integer = 10, fraction = 3) BigDecimal quantity,
        @NotBlank @Size(max = 40) String unit,
        @Min(0) @Max(10_000_000_000L) Long unitPriceRub,
        @Min(0) @Max(10_000_000_000L) Long totalAmountRub,
        @Size(max = 1000) String comment
    ) {
    }

    public record IncidentRequest(
        UUID workSessionId,
        @NotNull IncidentType incidentType,
        @NotBlank @Size(max = 2000) String description,
        @DecimalMin("-90") @DecimalMax("90") Double lat,
        @DecimalMin("-180") @DecimalMax("180") Double lon,
        Instant occurredAt
    ) {
    }

    public record IncidentResolveRequest(
        @NotBlank @Size(max = 2000) String resolution,
        @NotNull @Min(0) Long expectedVersion
    ) {
    }

    public record ContractorClaimRequest(
        @Min(0) @Max(1_000_000_000L) long claimedAmountRub,
        @Size(max = 2000) String comment
    ) {
    }

    public record FinancialDisputeRequest(
        @Min(0) @Max(1_000_000_000L) long claimedAmountRub,
        @NotBlank @Size(max = 2000) String reason
    ) {
    }

    public record FinancialDisputeResolveRequest(
        @NotNull FinancialDisputeStatus status,
        @Size(max = 2000) String resolution,
        @Min(0) @Max(1_000_000_000L) Long resolvedAmountRub,
        @NotNull @Min(0) Long expectedVersion
    ) {
    }

    public record ContractorRateView(
        UUID id, UUID contractorId, UUID settlementId, Instant validFrom, Instant validTo, BillingMode billingMode,
        BigDecimal hourlyRateRub, BigDecimal fixedFeeRub, int minBillableMinutes, int roundingMinutes,
        int nightRateMultiplierBps, String nightStartsAt, String nightEndsAt, boolean active, long version
    ) {
    }

    public record SeasonBudgetRequest(
        @NotNull UUID settlementId, @NotNull LocalDate seasonStart, @NotNull LocalDate seasonEnd,
        @Min(0) @Max(10_000_000_000L) long budgetRub, @Min(1) @Max(100) Integer warningThresholdPercent
    ) {
    }

    public record SeasonCloseSnapshotView(
        Instant snapshotAt, String source, int publishedSessions, int completedOperations, long totalBillableMinutes,
        BigDecimal totalCalculatedAmountRub, BigDecimal totalApprovedAmountRub, BigDecimal totalMaterialAmountRub,
        BigDecimal totalOperationSpendRub, double priorityCoveragePercent, double residentialCoveragePercent,
        int incidentCount, Integer homesCountSnapshot, Instant firstPublishedAt, Instant lastPublishedAt
    ) {
    }

    public record SeasonBudgetView(
        UUID id, UUID settlementId, LocalDate seasonStart, LocalDate seasonEnd,
        BigDecimal budgetRub, BigDecimal approvedSpentRub, BigDecimal adjustmentTotalRub,
        BigDecimal effectiveSpentRub, BigDecimal remainingRub, int warningThresholdPercent,
        SeasonStatus status, Instant activatedAt, String activatedBy, Instant closedAt, String closedBy,
        String closeReason, SeasonCloseSnapshotView closeSnapshot, UUID copiedFromId, long version
    ) {
    }


    public record SeasonAdjustmentRequest(
        @NotNull SeasonAdjustmentCategory category,
        @NotNull @DecimalMin("-10000000000.00") @DecimalMax("10000000000.00") @Digits(integer = 11, fraction = 2) BigDecimal amountRub,
        @NotBlank @Size(max = 2000) String reason,
        @NotBlank @Size(max = 1000) String publicExplanation,
        @Size(max = 1000) String referenceText,
        UUID reversesAdjustmentId
    ) {
    }

    public record SeasonAdjustmentView(
        UUID id, UUID seasonBudgetId, SeasonAdjustmentCategory category, BigDecimal amountRub,
        String reason, String publicExplanation, String referenceText, UUID reversesAdjustmentId, SeasonAdjustmentStatus status,
        String createdBy, Instant createdAt, String reviewedBy, Instant reviewedAt, String reviewReason,
        BigDecimal approvalScopeExposureRub, BigDecimal approvalThresholdRub, boolean splitGuardTriggered
    ) {
    }

    public record SeasonAdjustmentReviewRequest(
        @NotNull SeasonAdjustmentStatus status,
        @NotBlank @Size(max = 2000) String reason
    ) {
    }

    public record SeasonCloseRequest(
        @NotBlank @Size(max = 2000) String reason,
        @NotNull @Min(0) Long expectedVersion
    ) {
    }

    public record SeasonCopyRequest(
        @NotNull LocalDate seasonStart, @NotNull LocalDate seasonEnd,
        @Min(0) @Max(10_000_000_000L) Long budgetRub,
        @Min(1) @Max(100) Integer warningThresholdPercent
    ) {
    }

    public record MaterialView(
        UUID id, UUID operationId, UUID workSessionId, MaterialType materialType, BigDecimal quantity, String unit,
        BigDecimal unitPriceRub, BigDecimal totalAmountRub, String comment, String createdBy, Instant createdAt, long version
    ) {
    }

    public record IncidentView(
        UUID id, UUID operationId, UUID workSessionId, IncidentType incidentType, String status, String description,
        Double lat, Double lon, Instant occurredAt, Instant resolvedAt, String resolution, String createdBy, long version
    ) {
    }

    public record FinancialDisputeView(
        UUID id, UUID workSessionId, String status, BigDecimal claimedAmountRub, BigDecimal calculatedAmountRub,
        BigDecimal resolvedAmountRub, String reason, String resolution, String openedBy, Instant openedAt,
        String resolvedBy, Instant resolvedAt, long version
    ) {
    }
}
