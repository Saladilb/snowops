package com.snowops.web;

import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.ResidentIssueStatus;
import com.snowops.common.DomainEnums.ResidentIssueType;
import com.snowops.common.DomainEnums.WorkSessionMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class ResidentIssueApiModels {
    private ResidentIssueApiModels() {
    }

    public record ResidentIssueUpdateRequest(
        @NotNull ResidentIssueStatus status,
        @Size(max = 1200) String resolutionComment,
        @Size(max = 1200) String publicResolutionComment,
        @Size(max = 1200) String publicDescription,
        Boolean publishPhoto,
        Long expectedVersion
    ) {
    }

    public record ResidentRepeatRunRequest(
        UUID vehicleId,
        UUID contractorId,
        UUID weatherEventId,
        WorkSessionMode sessionMode,
        @Min(0) @Max(1_000_000_000L) Long hourlyRateRub,
        BillingMode billingMode,
        @Min(0) @Max(1_000_000_000L) Long fixedFeeRub,
        @Min(0) @Max(10080) Integer minBillableMinutes,
        @Min(0) @Max(1440) Integer roundingMinutes,
        @Size(max = 255) String driverName,
        @Size(max = 128) String tariffFingerprint,
        Boolean tariffConfirmed,
        Long expectedVersion
    ) {
    }

    public record ResidentRepeatRunPreview(
        WorkSessionMode sessionMode,
        String tariffSource,
        String tariffSourceLabel,
        boolean billable,
        BillingMode billingMode,
        long hourlyRateRub,
        long fixedFeeRub,
        int minBillableMinutes,
        int roundingMinutes,
        int nightRateMultiplierBps,
        String nightWindow,
        String fingerprint,
        boolean inheritedFromPilot,
        String warning
    ) {
    }

    public record ResidentIssuePublicationReviewRequest(
        @Size(max = 1200) String publicDescription,
        @Size(max = 1200) String publicResolutionComment,
        Boolean publishPhoto,
        @NotNull @Min(0) Long expectedVersion
    ) {
    }

    public record ResidentIssueView(
        UUID id,
        String publicCode,
        UUID settlementId,
        UUID roadSegmentId,
        String roadSegmentName,
        UUID linkedWorkSessionId,
        UUID linkedVehicleId,
        UUID linkedContractorId,
        UUID linkedWeatherEventId,
        WorkSessionMode linkedSessionMode,
        String linkedDriverName,
        Long linkedHourlyRateRub,
        UUID repeatSessionId,
        ResidentIssueType type,
        ResidentIssueStatus status,
        String description,
        String publicDescription,
        String resolutionComment,
        String publicResolutionComment,
        int supportCount,
        String photoUrl,
        boolean publicPhotoVisible,
        boolean publicationReviewRequired,
        Instant createdAt,
        Instant updatedAt,
        Instant resolvedAt,
        long version
    ) {
    }

    public record ResidentIssueSummary(
        int open,
        int newIssues,
        int planned,
        int inProgress,
        int resolved
    ) {
    }
}
