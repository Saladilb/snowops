package com.snowops.web;

import com.snowops.common.DomainEnums.NotificationChannel;
import com.snowops.common.DomainEnums.NotificationEventCategory;
import com.snowops.common.DomainEnums.NotificationStatus;
import com.snowops.common.DomainEnums.RecoveryPackageStatus;
import com.snowops.common.DomainEnums.RecoveryReplacementKind;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OperationalApiModels {
    private OperationalApiModels() {
    }

    public record RecoveryPackageView(
        UUID id,
        UUID settlementId,
        UUID workSessionId,
        UUID correctiveSessionId,
        String schemaVersion,
        String payloadSha256,
        String payloadHmacSha256,
        String provenance,
        long payloadSizeBytes,
        boolean contentAvailable,
        boolean replacementPending,
        RecoveryReplacementKind pendingReplacementKind,
        Instant replacementStartedAt,
        String replacementStartedBy,
        Instant contentExpiresAt,
        Instant reviewDueAt,
        Instant hardExpireAt,
        boolean reviewOverdue,
        boolean legalHold,
        Instant purgedAt,
        int contentRevision,
        Instant restoredAt,
        String restoredBy,
        int storageRepairCount,
        Instant lastStorageRepairAt,
        String lastStorageRepairBy,
        int gpsPointsCount,
        int mediaItemsCount,
        boolean lifecycleCommandPresent,
        Instant exportedAt,
        RecoveryPackageStatus status,
        String importedBy,
        Instant importedAt,
        String decidedBy,
        Instant decidedAt,
        String decisionReason,
        long version
    ) {
    }

    public record RecoveryDecisionRequest(
        @NotNull RecoveryPackageStatus status,
        UUID correctiveSessionId,
        @NotBlank @Size(max = 2000) String reason,
        @NotNull @Min(0) Long expectedVersion
    ) {
    }

    public record RecoveryRetentionRequest(
        boolean legalHold,
        @NotBlank @Size(max = 2000) String reason,
        @NotNull @Min(0) Long expectedVersion
    ) {
    }

    public record NotificationTargetRequest(
        @NotNull NotificationChannel channel,
        @NotBlank @Size(max = 255) String name,
        @Size(max = 2000) String destination,
        @Size(max = 2000) String secret,
        @NotEmpty @Size(max = 7) List<@NotNull NotificationEventCategory> eventCategories,
        boolean enabled,
        @Min(0) Long expectedVersion
    ) {
    }

    public record NotificationTargetView(
        UUID id,
        UUID settlementId,
        NotificationChannel channel,
        String name,
        String destinationMask,
        List<NotificationEventCategory> eventCategories,
        boolean enabled,
        String updatedBy,
        Instant updatedAt,
        long version
    ) {
    }

    public record NotificationQueueSummaryView(
        long pending, long retry, long sending, long failed, long delivered, long cancelled, long total
    ) {
    }

    public record NotificationDeliveryView(
        UUID id,
        UUID settlementId,
        UUID targetId,
        NotificationChannel channel,
        String destinationMask,
        String eventType,
        NotificationStatus status,
        int attempts,
        Instant nextAttemptAt,
        Instant sendStartedAt,
        Instant deliveredAt,
        String lastError,
        Instant cancelledAt,
        String cancelledReason,
        Instant createdAt,
        boolean payloadRedacted,
        Instant payloadRedactedAt,
        Instant deadLetteredAt,
        String deadLetterReason,
        UUID replayedFromId,
        int replaySequence,
        int replayCount,
        Instant lastReplayedAt,
        String lastReplayedBy
    ) {
    }

    public record OnboardingStepView(
        String key,
        String title,
        boolean complete,
        boolean blocking,
        String detail,
        String actionPath
    ) {
    }

    public record OnboardingView(
        UUID settlementId,
        int completedSteps,
        int totalSteps,
        boolean readyForTestRun,
        boolean readyForRealOperation,
        int quarantinedRecoveryPackages,
        List<OnboardingStepView> steps
    ) {
    }
}
