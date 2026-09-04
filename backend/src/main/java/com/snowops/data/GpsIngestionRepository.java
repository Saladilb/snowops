package com.snowops.data;

import com.snowops.common.DomainEnums.GpsQualityStatus;
import com.snowops.common.DomainEnums.TelemetryTrustLevel;
import com.snowops.data.TrackingRecords.BatchClaim;
import com.snowops.data.TrackingRecords.BatchReceipt;
import com.snowops.data.TrackingRecords.PreviousPoint;
import com.snowops.data.TrackingRecords.RoadMatch;
import com.snowops.model.GpsPoint;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class GpsIngestionRepository {
    @PersistenceContext
    private EntityManager entityManager;

    @SuppressWarnings("unchecked")
    public List<GpsPoint> gpsPoints(UUID sessionId) {
        return entityManager.createNativeQuery("""
                SELECT p.*
                FROM gps_points p
                JOIN work_sessions ws ON ws.id = p.work_session_id
                WHERE p.work_session_id = :sessionId
                  AND p.quality_status <> 'REJECTED'
                  AND ws.started_at IS NOT NULL
                  AND p.recorded_at >= ws.started_at
                  AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
                  AND NOT EXISTS (
                    SELECT 1 FROM work_session_pauses pause
                    WHERE pause.work_session_id = p.work_session_id
                      AND p.recorded_at >= pause.started_at
                      AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
                  )
                ORDER BY p.recorded_at
                """, GpsPoint.class)
            .setParameter("sessionId", sessionId)
            .getResultList();
    }

    public Optional<PreviousPoint> latestAcceptedPoint(UUID sessionId, Instant before) {
        Object[] row = (Object[]) entityManager.createNativeQuery("""
                SELECT p.recorded_at, ST_Y(p.position), ST_X(p.position), p.speed_mps, p.assigned_road_segment_id
                FROM gps_points p
                JOIN work_sessions ws ON ws.id = p.work_session_id
                WHERE p.work_session_id = :sessionId AND p.quality_status = 'ACCEPTED'
                  AND ws.started_at IS NOT NULL
                  AND p.recorded_at >= ws.started_at
                  AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
                  AND p.recorded_at < :before
                  AND p.recorded_at >= COALESCE((
                    SELECT max(pause.ended_at) FROM work_session_pauses pause
                    WHERE pause.work_session_id = :sessionId
                      AND pause.ended_at IS NOT NULL AND pause.ended_at <= :before
                  ), ws.started_at)
                  AND NOT EXISTS (
                    SELECT 1 FROM work_session_pauses pause
                    WHERE pause.work_session_id = p.work_session_id
                      AND p.recorded_at >= pause.started_at
                      AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
                  )
                ORDER BY p.recorded_at DESC LIMIT 1
                """).setParameter("sessionId", sessionId).setParameter("before", before)
            .getResultStream().findFirst().orElse(null);
        if (row == null) return Optional.empty();
        return Optional.of(new PreviousPoint(toInstant(row[0]), ((Number) row[1]).doubleValue(),
            ((Number) row[2]).doubleValue(), row[3] == null ? null : ((Number) row[3]).doubleValue(),
            row[4] == null ? null : (UUID) row[4]));
    }

    public Optional<PreviousPoint> nextAcceptedPoint(UUID sessionId, Instant after) {
        Object[] row = (Object[]) entityManager.createNativeQuery("""
                SELECT p.recorded_at, ST_Y(p.position), ST_X(p.position), p.speed_mps, p.assigned_road_segment_id
                FROM gps_points p
                JOIN work_sessions ws ON ws.id = p.work_session_id
                WHERE p.work_session_id = :sessionId AND p.quality_status = 'ACCEPTED'
                  AND ws.started_at IS NOT NULL
                  AND p.recorded_at >= ws.started_at
                  AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
                  AND p.recorded_at > :after
                  AND p.recorded_at < COALESCE((
                    SELECT min(pause.started_at) FROM work_session_pauses pause
                    WHERE pause.work_session_id = :sessionId AND pause.started_at > :after
                  ), ws.ended_at, 'infinity'::timestamptz)
                  AND NOT EXISTS (
                    SELECT 1 FROM work_session_pauses pause
                    WHERE pause.work_session_id = p.work_session_id
                      AND p.recorded_at >= pause.started_at
                      AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
                  )
                ORDER BY p.recorded_at ASC LIMIT 1
                """).setParameter("sessionId", sessionId).setParameter("after", after)
            .getResultStream().findFirst().orElse(null);
        if (row == null) return Optional.empty();
        return Optional.of(new PreviousPoint(toInstant(row[0]), ((Number) row[1]).doubleValue(),
            ((Number) row[2]).doubleValue(), row[3] == null ? null : ((Number) row[3]).doubleValue(),
            row[4] == null ? null : (UUID) row[4]));
    }

    @SuppressWarnings("unchecked")
    public List<RoadMatch> closestScopeRoads(UUID sessionId, double lat, double lon, double maxDistanceMeters) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT s.road_segment_id,
                       ST_Distance(s.geometry_snapshot::geography,
                           ST_SetSRID(ST_MakePoint(:lon,:lat),4326)::geography) AS distance_m,
                       s.road_name_snapshot
                FROM work_session_road_scope s
                WHERE s.work_session_id = :sessionId
                  AND ST_DWithin(s.geometry_snapshot::geography,
                      ST_SetSRID(ST_MakePoint(:lon,:lat),4326)::geography, :maxDistance)
                ORDER BY distance_m LIMIT 4
                """).setParameter("sessionId", sessionId).setParameter("lat", lat).setParameter("lon", lon)
            .setParameter("maxDistance", maxDistanceMeters).getResultList();
        return rows.stream().map(row -> new RoadMatch((UUID) row[0], ((Number) row[1]).doubleValue(), (String) row[2])).toList();
    }

    public int insertGpsPointIfAbsent(UUID sessionId, UUID vehicleId, Instant recordedAt,
                                      double lat, double lon, Double accuracyM, Double speedMps,
                                      Double headingDeg, Double batteryLevel, String source) {
        return insertGpsPointV10IfAbsent(sessionId, vehicleId, recordedAt, lat, lon, accuracyM, speedMps,
            headingDeg, batteryLevel, source, source, GpsQualityStatus.ACCEPTED, null, null,
            null, null, false, null, null, null, TelemetryTrustLevel.BROWSER_WEAK);
    }

    public int insertGpsPointV10IfAbsent(UUID sessionId, UUID vehicleId, Instant recordedAt,
                                         double lat, double lon, Double accuracyM, Double speedMps,
                                         Double headingDeg, Double batteryLevel, String source, String claimedSource,
                                         GpsQualityStatus qualityStatus, String qualityReason, Double derivedSpeedMps,
                                         UUID assignedRoadId, Double assignmentDistanceM, boolean assignmentAmbiguous,
                                         String deviceId, Boolean signatureValid, Long sequenceNumber,
                                         TelemetryTrustLevel trustLevel) {
        return entityManager.createNativeQuery("""
                INSERT INTO gps_points(
                    id, work_session_id, vehicle_id, recorded_at, position, accuracy_m, speed_mps,
                    heading_deg, battery_level, source, claimed_source, quality_status, quality_reason,
                    server_received_at, derived_speed_mps, assigned_road_segment_id, assignment_distance_m,
                    assignment_ambiguous, device_id, signature_valid, sequence_number, trust_level, created_at
                ) VALUES (
                    :id, :sessionId, :vehicleId, :recordedAt, ST_GeomFromText(:wkt,4326), :accuracyM, :speedMps,
                    :headingDeg, :batteryLevel, :source, :claimedSource, :qualityStatus, :qualityReason,
                    now(), :derivedSpeedMps, :assignedRoadId, :assignmentDistanceM,
                    :assignmentAmbiguous, :deviceId, :signatureValid, :sequenceNumber, :trustLevel, now()
                ) ON CONFLICT (work_session_id, recorded_at) DO NOTHING
                """).setParameter("id", UUID.randomUUID()).setParameter("sessionId", sessionId)
            .setParameter("vehicleId", vehicleId).setParameter("recordedAt", recordedAt)
            .setParameter("wkt", "POINT (" + lon + " " + lat + ")")
            .setParameter("accuracyM", accuracyM).setParameter("speedMps", speedMps)
            .setParameter("headingDeg", headingDeg).setParameter("batteryLevel", batteryLevel)
            .setParameter("source", source).setParameter("claimedSource", claimedSource)
            .setParameter("qualityStatus", qualityStatus.name()).setParameter("qualityReason", qualityReason)
            .setParameter("derivedSpeedMps", derivedSpeedMps).setParameter("assignedRoadId", assignedRoadId)
            .setParameter("assignmentDistanceM", assignmentDistanceM).setParameter("assignmentAmbiguous", assignmentAmbiguous)
            .setParameter("deviceId", deviceId).setParameter("signatureValid", signatureValid)
            .setParameter("sequenceNumber", sequenceNumber)
            .setParameter("trustLevel", trustLevel.name()).executeUpdate();
    }

    public BatchClaim claimBatch(UUID sessionId, int total, String source, String clientBatchId,
                                 String payloadSha256, String remoteAddr) {
        UUID receiptId = UUID.randomUUID();
        int inserted = entityManager.createNativeQuery("""
                INSERT INTO gps_batch_events(id, work_session_id, total_points, accepted_points,
                    suspicious_points, rejected_points, source, client_batch_id, payload_sha256, remote_addr)
                VALUES (:id,:sessionId,:total,0,0,0,:source,:clientBatchId,:payloadSha256,:remoteAddr)
                ON CONFLICT (work_session_id, client_batch_id) WHERE client_batch_id IS NOT NULL DO NOTHING
                """).setParameter("id", receiptId).setParameter("sessionId", sessionId)
            .setParameter("total", total).setParameter("source", source)
            .setParameter("clientBatchId", clientBatchId).setParameter("payloadSha256", payloadSha256)
            .setParameter("remoteAddr", remoteAddr).executeUpdate();
        if (inserted > 0) return new BatchClaim(true, receiptId, null);
        return new BatchClaim(false, null, batchReceipt(sessionId, clientBatchId).orElse(null));
    }

    public Optional<BatchReceipt> batchReceipt(UUID sessionId, String clientBatchId) {
        Object[] row = (Object[]) entityManager.createNativeQuery("""
                SELECT id, total_points, accepted_points, suspicious_points, rejected_points,
                       payload_sha256, completed_at
                FROM gps_batch_events
                WHERE work_session_id = :sessionId AND client_batch_id = :clientBatchId
                """).setParameter("sessionId", sessionId).setParameter("clientBatchId", clientBatchId)
            .getResultStream().findFirst().orElse(null);
        if (row == null) return Optional.empty();
        return Optional.of(new BatchReceipt((UUID) row[0], ((Number) row[1]).intValue(),
            ((Number) row[2]).intValue(), ((Number) row[3]).intValue(), ((Number) row[4]).intValue(),
            (String) row[5], row[6] == null ? null : toInstant(row[6])));
    }

    public BatchReceipt completeBatch(UUID receiptId, UUID sessionId, int total, int accepted, int suspicious, int rejected,
                                      String clientBatchId, String payloadSha256, String remoteAddr) {
        entityManager.createNativeQuery("""
                UPDATE gps_batch_events
                SET total_points = :total, accepted_points = :accepted,
                    suspicious_points = :suspicious, rejected_points = :rejected,
                    payload_sha256 = :payloadSha256, remote_addr = :remoteAddr, completed_at = now()
                WHERE id = :receiptId AND work_session_id = :sessionId AND client_batch_id = :clientBatchId
                """).setParameter("receiptId", receiptId).setParameter("sessionId", sessionId)
            .setParameter("clientBatchId", clientBatchId).setParameter("payloadSha256", payloadSha256)
            .setParameter("total", total).setParameter("accepted", accepted)
            .setParameter("suspicious", suspicious).setParameter("rejected", rejected)
            .setParameter("remoteAddr", remoteAddr).executeUpdate();
        return batchReceipt(sessionId, clientBatchId).orElseThrow();
    }

    public boolean acceptDeviceSequence(UUID sessionId, String deviceId, long sequenceNumber) {
        return entityManager.createNativeQuery("""
                INSERT INTO telemetry_device_sequences(work_session_id, device_id, last_sequence_number, updated_at)
                VALUES (:sessionId, :deviceId, :sequenceNumber, now())
                ON CONFLICT (work_session_id, device_id) DO UPDATE
                SET last_sequence_number = EXCLUDED.last_sequence_number, updated_at = now()
                WHERE telemetry_device_sequences.last_sequence_number < EXCLUDED.last_sequence_number
                """).setParameter("sessionId", sessionId).setParameter("deviceId", deviceId)
            .setParameter("sequenceNumber", sequenceNumber).executeUpdate() > 0;
    }

    private Instant toInstant(Object value) {
        if (value instanceof Instant instant) return instant;
        if (value instanceof OffsetDateTime offsetDateTime) return offsetDateTime.toInstant();
        if (value instanceof Timestamp timestamp) return timestamp.toInstant();
        throw new IllegalStateException("Unsupported database timestamp: " + value);
    }
}
