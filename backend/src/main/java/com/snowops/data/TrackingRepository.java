package com.snowops.data;

import com.snowops.common.DomainEnums.GpsQualityStatus;
import com.snowops.common.DomainEnums.TelemetryTrustLevel;
import com.snowops.data.TrackingRecords.*;
import com.snowops.model.GpsPoint;
import com.snowops.model.RoadSegment;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Stable tracking persistence facade. SQL is separated by responsibility so pause handling,
 * GPS ingestion receipts, coverage work claiming and PostGIS coverage reads can evolve independently.
 */
@Repository
public class TrackingRepository {
    private final TrackingPauseRepository pauses;
    private final GpsIngestionRepository ingestion;
    private final CoverageWorkRepository coverageWork;
    private final CoverageQueryRepository coverageQueries;

    public TrackingRepository(TrackingPauseRepository pauses,
                              GpsIngestionRepository ingestion,
                              CoverageWorkRepository coverageWork,
                              CoverageQueryRepository coverageQueries) {
        this.pauses = pauses;
        this.ingestion = ingestion;
        this.coverageWork = coverageWork;
        this.coverageQueries = coverageQueries;
    }

    public boolean hasOpenPause(UUID sessionId) {
        return pauses.hasOpenPause(sessionId);
    }

    public void openPause(UUID sessionId, Instant startedAt) {
        pauses.openPause(sessionId, startedAt);
    }

    public void closeOpenPause(UUID sessionId, Instant endedAt) {
        pauses.closeOpenPause(sessionId, endedAt);
    }

    public Optional<Instant> latestClosedPauseEnd(UUID sessionId) {
        return pauses.latestClosedPauseEnd(sessionId);
    }

    public boolean timestampInsidePause(UUID sessionId, Instant timestamp) {
        return pauses.timestampInsidePause(sessionId, timestamp);
    }

    public boolean intervalOverlapsPause(UUID sessionId, Instant startedAt, Instant endedAt) {
        return pauses.intervalOverlapsPause(sessionId, startedAt, endedAt);
    }

    @SuppressWarnings("unchecked")
    public List<PauseInterval> pauseIntervals(UUID sessionId) {
        return pauses.pauseIntervals(sessionId);
    }

    @SuppressWarnings("unchecked")
    public List<GpsPoint> gpsPoints(UUID sessionId) {
        return ingestion.gpsPoints(sessionId);
    }

    public Optional<PreviousPoint> latestAcceptedPoint(UUID sessionId, Instant before) {
        return ingestion.latestAcceptedPoint(sessionId, before);
    }

    public Optional<PreviousPoint> nextAcceptedPoint(UUID sessionId, Instant after) {
        return ingestion.nextAcceptedPoint(sessionId, after);
    }

    @SuppressWarnings("unchecked")
    public List<RoadMatch> closestScopeRoads(UUID sessionId, double lat, double lon, double maxDistanceMeters) {
        return ingestion.closestScopeRoads(sessionId, lat, lon, maxDistanceMeters);
    }

    public int insertGpsPointIfAbsent(UUID sessionId, UUID vehicleId, Instant recordedAt,
                                      double lat, double lon, Double accuracyM, Double speedMps,
                                      Double headingDeg, Double batteryLevel, String source) {
        return ingestion.insertGpsPointIfAbsent(sessionId, vehicleId, recordedAt, lat, lon, accuracyM, speedMps, headingDeg, batteryLevel, source);
    }

    public int insertGpsPointV10IfAbsent(UUID sessionId, UUID vehicleId, Instant recordedAt,
                                         double lat, double lon, Double accuracyM, Double speedMps,
                                         Double headingDeg, Double batteryLevel, String source, String claimedSource,
                                         GpsQualityStatus qualityStatus, String qualityReason, Double derivedSpeedMps,
                                         UUID assignedRoadId, Double assignmentDistanceM, boolean assignmentAmbiguous,
                                         String deviceId, Boolean signatureValid, Long sequenceNumber,
                                         TelemetryTrustLevel trustLevel) {
        return ingestion.insertGpsPointV10IfAbsent(sessionId, vehicleId, recordedAt, lat, lon, accuracyM, speedMps, headingDeg, batteryLevel, source, claimedSource, qualityStatus, qualityReason, derivedSpeedMps, assignedRoadId, assignmentDistanceM, assignmentAmbiguous, deviceId, signatureValid, sequenceNumber, trustLevel);
    }

    public BatchClaim claimBatch(UUID sessionId, int total, String source, String clientBatchId,
                                 String payloadSha256, String remoteAddr) {
        return ingestion.claimBatch(sessionId, total, source, clientBatchId, payloadSha256, remoteAddr);
    }

    public Optional<BatchReceipt> batchReceipt(UUID sessionId, String clientBatchId) {
        return ingestion.batchReceipt(sessionId, clientBatchId);
    }

    public BatchReceipt completeBatch(UUID receiptId, UUID sessionId, int total, int accepted, int suspicious, int rejected,
                                      String clientBatchId, String payloadSha256, String remoteAddr) {
        return ingestion.completeBatch(receiptId, sessionId, total, accepted, suspicious, rejected, clientBatchId, payloadSha256, remoteAddr);
    }

    public boolean acceptDeviceSequence(UUID sessionId, String deviceId, long sequenceNumber) {
        return ingestion.acceptDeviceSequence(sessionId, deviceId, sequenceNumber);
    }

    public long markCoverageDirty(UUID sessionId, Instant receivedAt) {
        return coverageWork.markCoverageDirty(sessionId, receivedAt);
    }

    @SuppressWarnings("unchecked")
    public List<CoverageRecalculationClaim> claimDirtySessions(Instant requestedBefore, int limit,
                                                                String workerId, Instant leaseUntil) {
        return coverageWork.claimDirtySessions(requestedBefore, limit, workerId, leaseUntil);
    }

    public CoverageRecalculationState coverageRecalculationState(UUID sessionId) {
        return coverageWork.coverageRecalculationState(sessionId);
    }

    public boolean coverageClaimIsCurrent(UUID sessionId, String workerId, long generation) {
        return coverageWork.coverageClaimIsCurrent(sessionId, workerId, generation);
    }

    public void releaseCoverageClaim(UUID sessionId, String workerId) {
        coverageWork.releaseCoverageClaim(sessionId, workerId);
    }

    public void markCoverageRecalculated(UUID sessionId, String workerId, long claimedGeneration, Instant at) {
        coverageWork.markCoverageRecalculated(sessionId, workerId, claimedGeneration, at);
    }

    public void markImmediateCoverageRecalculated(UUID sessionId, long claimedGeneration, Instant at) {
        coverageWork.markImmediateCoverageRecalculated(sessionId, claimedGeneration, at);
    }

    public int gpsPointCount(UUID sessionId) {
        return coverageQueries.gpsPointCount(sessionId);
    }

    public Optional<RoadSegment> closestRoad(UUID settlementId, double lat, double lon, double distanceMeters) {
        return coverageQueries.closestRoad(settlementId, lat, lon, distanceMeters);
    }

    public int lowAccuracyNearbyPointCount(UUID sessionId, UUID roadId, double distanceMeters, double maxAccuracyMeters) {
        return coverageQueries.lowAccuracyNearbyPointCount(sessionId, roadId, distanceMeters, maxAccuracyMeters);
    }

    @SuppressWarnings("unchecked")
    public List<CoverageCandidate> coverageCandidates(UUID sessionId, UUID roadId,
                                                      double distanceMeters, double maxAccuracyMeters) {
        return coverageQueries.coverageCandidates(sessionId, roadId, distanceMeters, maxAccuracyMeters);
    }

    public Optional<UUID> closestRoadToLatestPoint(UUID sessionId, double distanceMeters) {
        return coverageQueries.closestRoadToLatestPoint(sessionId, distanceMeters);
    }

    @SuppressWarnings("unchecked")
    public List<SessionCoverageCandidate> coverageCandidatesForSession(UUID sessionId,
                                                                        double distanceMeters,
                                                                        double maxAccuracyMeters) {
        return coverageQueries.coverageCandidatesForSession(sessionId, distanceMeters, maxAccuracyMeters);
    }

    @SuppressWarnings("unchecked")
    public java.util.Map<UUID, Integer> lowAccuracyCountsForSession(UUID sessionId, double maxAccuracyMeters) {
        return coverageQueries.lowAccuracyCountsForSession(sessionId, maxAccuracyMeters);
    }

    public long countQuality(UUID sessionId, GpsQualityStatus status) {
        return coverageQueries.countQuality(sessionId, status);
    }

}
