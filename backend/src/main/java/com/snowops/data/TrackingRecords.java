package com.snowops.data;

import com.snowops.common.DomainEnums.GpsQualityStatus;
import com.snowops.common.DomainEnums.TelemetryTrustLevel;

import java.time.Instant;
import java.util.UUID;

/** Shared immutable persistence projections used by the tracking facade and its focused repositories. */
public final class TrackingRecords {
    private TrackingRecords() {}

    public record CoverageRecalculationClaim(UUID sessionId, long generation) {}
    public record CoverageRecalculationState(long generation, boolean pending) {}

    public record PauseInterval(Instant startedAt, Instant endedAt) {
        public boolean contains(Instant value) {
            if (value == null || value.isBefore(startedAt)) return false;
            return endedAt == null || !value.isAfter(endedAt);
        }
    }

    public record PreviousPoint(Instant recordedAt, double lat, double lon, Double speedMps, UUID assignedRoadId) {}
    public record RoadMatch(UUID roadId, double distanceMeters, String roadName) {}
    public record CoverageCandidate(double fraction, Instant recordedAt, Double accuracyM, Double speedMps,
                                    GpsQualityStatus qualityStatus, boolean ambiguous, TelemetryTrustLevel trustLevel) {}
    public record SessionCoverageCandidate(UUID roadId, double fraction, Instant recordedAt,
                                           Double accuracyM, Double speedMps,
                                           GpsQualityStatus qualityStatus, boolean ambiguous,
                                           TelemetryTrustLevel trustLevel) {}
    public record BatchClaim(boolean claimed, UUID receiptId, BatchReceipt existing) {}
    public record BatchReceipt(UUID receiptId, int total, int accepted, int suspicious, int rejected,
                               String payloadSha256, Instant completedAt) {}
}
