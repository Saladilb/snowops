package com.snowops.data;

import com.snowops.common.DomainEnums.GpsQualityStatus;
import com.snowops.common.DomainEnums.TelemetryTrustLevel;
import com.snowops.data.TrackingRecords.CoverageCandidate;
import com.snowops.data.TrackingRecords.SessionCoverageCandidate;
import com.snowops.model.GpsPoint;
import com.snowops.model.RoadSegment;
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
public class CoverageQueryRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public int gpsPointCount(UUID sessionId) {
        return entityManager.createQuery("select count(p) from GpsPoint p where p.workSession.id = :sessionId", Long.class)
            .setParameter("sessionId", sessionId).getSingleResult().intValue();
    }

    public Optional<RoadSegment> closestRoad(UUID settlementId, double lat, double lon, double distanceMeters) {
        Object value = entityManager.createNativeQuery("""
                SELECT r.id FROM road_segments r WHERE r.settlement_id = :settlementId
                  AND r.archived_at IS NULL
                  AND ST_DWithin(r.geometry::geography, ST_SetSRID(ST_MakePoint(:lon,:lat),4326)::geography, :distanceMeters)
                ORDER BY ST_Distance(r.geometry::geography, ST_SetSRID(ST_MakePoint(:lon,:lat),4326)::geography)
                LIMIT 1
                """).setParameter("settlementId", settlementId).setParameter("lat", lat).setParameter("lon", lon)
            .setParameter("distanceMeters", distanceMeters).getResultStream().findFirst().orElse(null);
        return value == null ? Optional.empty() : Optional.ofNullable(entityManager.find(RoadSegment.class, (UUID) value));
    }

    public int lowAccuracyNearbyPointCount(UUID sessionId, UUID roadId, double distanceMeters, double maxAccuracyMeters) {
        Number count = (Number) entityManager.createNativeQuery("""
                SELECT count(*) FROM work_session_road_scope s
                JOIN work_sessions ws ON ws.id = s.work_session_id
                JOIN gps_points p ON p.work_session_id = s.work_session_id
                WHERE s.work_session_id = :sessionId AND s.road_segment_id = :roadId
                  AND ws.started_at IS NOT NULL AND p.recorded_at >= ws.started_at
                  AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
                  AND p.quality_status <> 'REJECTED'
                  AND ST_DWithin(s.geometry_snapshot::geography, p.position::geography, :distanceMeters)
                  AND p.accuracy_m IS NOT NULL AND p.accuracy_m > :maxAccuracyMeters
                  AND NOT EXISTS (
                    SELECT 1 FROM work_session_pauses pause
                    WHERE pause.work_session_id = p.work_session_id
                      AND p.recorded_at >= pause.started_at
                      AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
                  )
                """).setParameter("sessionId", sessionId).setParameter("roadId", roadId)
            .setParameter("distanceMeters", distanceMeters).setParameter("maxAccuracyMeters", maxAccuracyMeters)
            .getSingleResult();
        return count.intValue();
    }

    @SuppressWarnings("unchecked")
    public List<CoverageCandidate> coverageCandidates(UUID sessionId, UUID roadId,
                                                      double distanceMeters, double maxAccuracyMeters) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT ST_LineLocatePoint(s.geometry_snapshot, p.position), p.recorded_at,
                       p.accuracy_m, COALESCE(p.derived_speed_mps,p.speed_mps),
                       p.quality_status, p.assignment_ambiguous, p.trust_level
                FROM work_session_road_scope s
                JOIN work_sessions ws ON ws.id = s.work_session_id
                JOIN gps_points p ON p.work_session_id = s.work_session_id
                WHERE s.work_session_id = :sessionId AND s.road_segment_id = :roadId
                  AND ws.started_at IS NOT NULL AND p.recorded_at >= ws.started_at
                  AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
                  AND p.assigned_road_segment_id = s.road_segment_id
                  AND p.quality_status IN ('ACCEPTED','SUSPICIOUS')
                  AND ST_DWithin(s.geometry_snapshot::geography, p.position::geography, :distanceMeters)
                  AND (p.accuracy_m IS NULL OR p.accuracy_m <= :maxAccuracyMeters)
                  AND NOT EXISTS (
                    SELECT 1 FROM work_session_pauses pause
                    WHERE pause.work_session_id = p.work_session_id AND p.recorded_at >= pause.started_at
                      AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
                  ) ORDER BY p.recorded_at
                """).setParameter("sessionId", sessionId).setParameter("roadId", roadId)
            .setParameter("distanceMeters", distanceMeters).setParameter("maxAccuracyMeters", maxAccuracyMeters)
            .getResultList();
        return rows.stream().map(row -> new CoverageCandidate(
            ((Number) row[0]).doubleValue(), toInstant(row[1]),
            row[2] == null ? null : ((Number) row[2]).doubleValue(),
            row[3] == null ? null : ((Number) row[3]).doubleValue(),
            GpsQualityStatus.valueOf((String) row[4]), Boolean.TRUE.equals(row[5]),
            TelemetryTrustLevel.valueOf((String) row[6]))).toList();
    }

    public Optional<UUID> closestRoadToLatestPoint(UUID sessionId, double distanceMeters) {
        Object value = entityManager.createNativeQuery("""
                SELECT s.road_segment_id FROM work_session_road_scope s
                JOIN LATERAL (
                    SELECT p.position FROM gps_points p
                    JOIN work_sessions ws ON ws.id = p.work_session_id
                    WHERE p.work_session_id = s.work_session_id
                      AND p.quality_status IN ('ACCEPTED','SUSPICIOUS')
                      AND ws.started_at IS NOT NULL AND p.recorded_at >= ws.started_at
                      AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
                      AND NOT EXISTS (
                        SELECT 1 FROM work_session_pauses pause
                        WHERE pause.work_session_id = p.work_session_id
                          AND p.recorded_at >= pause.started_at
                          AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
                      )
                    ORDER BY p.recorded_at DESC LIMIT 1
                ) latest ON true
                WHERE s.work_session_id = :sessionId
                  AND ST_DWithin(s.geometry_snapshot::geography, latest.position::geography, :distanceMeters)
                ORDER BY ST_Distance(s.geometry_snapshot::geography, latest.position::geography) LIMIT 1
                """).setParameter("sessionId", sessionId).setParameter("distanceMeters", distanceMeters)
            .getResultStream().findFirst().orElse(null);
        return value == null ? Optional.empty() : Optional.of((UUID) value);
    }

    @SuppressWarnings("unchecked")
    public List<SessionCoverageCandidate> coverageCandidatesForSession(UUID sessionId,
                                                                        double distanceMeters,
                                                                        double maxAccuracyMeters) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT s.road_segment_id, ST_LineLocatePoint(s.geometry_snapshot, p.position),
                       p.recorded_at, p.accuracy_m, COALESCE(p.derived_speed_mps,p.speed_mps),
                       p.quality_status, p.assignment_ambiguous, p.trust_level
                FROM work_session_road_scope s
                JOIN work_sessions ws ON ws.id = s.work_session_id
                JOIN gps_points p ON p.work_session_id = s.work_session_id
                  AND p.assigned_road_segment_id = s.road_segment_id
                WHERE s.work_session_id = :sessionId
                  AND ws.started_at IS NOT NULL AND p.recorded_at >= ws.started_at
                  AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
                  AND p.quality_status IN ('ACCEPTED','SUSPICIOUS')
                  AND ST_DWithin(s.geometry_snapshot::geography, p.position::geography, :distanceMeters)
                  AND (p.accuracy_m IS NULL OR p.accuracy_m <= :maxAccuracyMeters)
                  AND NOT EXISTS (
                    SELECT 1 FROM work_session_pauses pause
                    WHERE pause.work_session_id = p.work_session_id AND p.recorded_at >= pause.started_at
                      AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
                  )
                ORDER BY s.road_segment_id, p.recorded_at
                """).setParameter("sessionId", sessionId)
            .setParameter("distanceMeters", distanceMeters)
            .setParameter("maxAccuracyMeters", maxAccuracyMeters)
            .getResultList();
        return rows.stream().map(row -> new SessionCoverageCandidate(
            (UUID) row[0], ((Number) row[1]).doubleValue(), toInstant(row[2]),
            row[3] == null ? null : ((Number) row[3]).doubleValue(),
            row[4] == null ? null : ((Number) row[4]).doubleValue(),
            GpsQualityStatus.valueOf((String) row[5]), Boolean.TRUE.equals(row[6]),
            TelemetryTrustLevel.valueOf((String) row[7]))).toList();
    }

    @SuppressWarnings("unchecked")
    public java.util.Map<UUID, Integer> lowAccuracyCountsForSession(UUID sessionId, double maxAccuracyMeters) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT assigned_road_segment_id, count(*)
                FROM gps_points p
                JOIN work_sessions ws ON ws.id = p.work_session_id
                WHERE p.work_session_id = :sessionId AND p.assigned_road_segment_id IS NOT NULL
                  AND ws.started_at IS NOT NULL AND p.recorded_at >= ws.started_at
                  AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
                  AND p.quality_status <> 'REJECTED' AND p.accuracy_m > :maxAccuracyMeters
                  AND NOT EXISTS (
                    SELECT 1 FROM work_session_pauses pause
                    WHERE pause.work_session_id = p.work_session_id
                      AND p.recorded_at >= pause.started_at
                      AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
                  )
                GROUP BY p.assigned_road_segment_id
                """).setParameter("sessionId", sessionId).setParameter("maxAccuracyMeters", maxAccuracyMeters)
            .getResultList();
        java.util.Map<UUID, Integer> result = new java.util.HashMap<>();
        rows.forEach(row -> result.put((UUID) row[0], ((Number) row[1]).intValue()));
        return result;
    }

    public long countQuality(UUID sessionId, GpsQualityStatus status) {
        Number count = (Number) entityManager.createNativeQuery("""
                SELECT count(*)
                FROM gps_points p
                JOIN work_sessions ws ON ws.id = p.work_session_id
                WHERE p.work_session_id = :sessionId
                  AND p.quality_status = :status
                  AND ws.started_at IS NOT NULL
                  AND p.recorded_at >= ws.started_at
                  AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
                  AND NOT EXISTS (
                    SELECT 1 FROM work_session_pauses pause
                    WHERE pause.work_session_id = p.work_session_id
                      AND p.recorded_at >= pause.started_at
                      AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
                  )
                """).setParameter("sessionId", sessionId).setParameter("status", status.name()).getSingleResult();
        return count.longValue();
    }

    private Instant toInstant(Object value) {
        if (value instanceof Instant instant) return instant;
        if (value instanceof OffsetDateTime offsetDateTime) return offsetDateTime.toInstant();
        if (value instanceof Timestamp timestamp) return timestamp.toInstant();
        throw new IllegalStateException("Unsupported database timestamp: " + value);
    }
}
