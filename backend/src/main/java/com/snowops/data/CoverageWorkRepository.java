package com.snowops.data;

import com.snowops.data.TrackingRecords.CoverageRecalculationClaim;
import com.snowops.data.TrackingRecords.CoverageRecalculationState;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class CoverageWorkRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public long markCoverageDirty(UUID sessionId, Instant receivedAt) {
        Number generation = (Number) entityManager.createNativeQuery("""
                UPDATE work_sessions
                SET coverage_recalc_requested_at = COALESCE(coverage_recalc_requested_at, :receivedAt),
                    coverage_recalc_generation = coverage_recalc_generation + 1,
                    last_gps_received_at = GREATEST(COALESCE(last_gps_received_at, :receivedAt), :receivedAt),
                    gps_health_status = 'OK'
                WHERE id = :sessionId
                RETURNING coverage_recalc_generation
                """).setParameter("sessionId", sessionId).setParameter("receivedAt", receivedAt).getSingleResult();
        return generation.longValue();
    }

    @SuppressWarnings("unchecked")
    public List<CoverageRecalculationClaim> claimDirtySessions(Instant requestedBefore, int limit,
                                                                String workerId, Instant leaseUntil) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT id, coverage_recalc_generation FROM work_sessions
                    WHERE coverage_recalc_requested_at IS NOT NULL
                      AND coverage_recalc_requested_at <= :requestedBefore
                      AND status IN ('ACTIVE','PAUSED','COMPLETED')
                      AND (coverage_claimed_until IS NULL OR coverage_claimed_until < now())
                    ORDER BY coverage_recalc_requested_at
                    FOR UPDATE SKIP LOCKED
                    LIMIT :limit
                )
                UPDATE work_sessions w
                SET coverage_claimed_by = :workerId, coverage_claimed_until = :leaseUntil
                FROM candidates c
                WHERE w.id = c.id
                RETURNING w.id, w.coverage_recalc_generation
                """).setParameter("requestedBefore", requestedBefore).setParameter("limit", limit)
            .setParameter("workerId", workerId).setParameter("leaseUntil", leaseUntil).getResultList();
        return rows.stream().map(row -> new CoverageRecalculationClaim(
            (UUID) row[0], ((Number) row[1]).longValue())).toList();
    }

    public CoverageRecalculationState coverageRecalculationState(UUID sessionId) {
        Object[] row = (Object[]) entityManager.createNativeQuery("""
                SELECT coverage_recalc_generation, coverage_recalc_requested_at
                FROM work_sessions WHERE id = :sessionId
                """).setParameter("sessionId", sessionId).getSingleResult();
        return new CoverageRecalculationState(((Number) row[0]).longValue(), row[1] != null);
    }

    public boolean coverageClaimIsCurrent(UUID sessionId, String workerId, long generation) {
        Number count = (Number) entityManager.createNativeQuery("""
                SELECT count(*) FROM work_sessions
                WHERE id = :sessionId
                  AND coverage_claimed_by = :workerId
                  AND coverage_recalc_generation = :generation
                  AND coverage_recalc_requested_at IS NOT NULL
                  AND coverage_claimed_until > now()
                """).setParameter("sessionId", sessionId).setParameter("workerId", workerId)
            .setParameter("generation", generation).getSingleResult();
        return count.longValue() == 1;
    }

    public void releaseCoverageClaim(UUID sessionId, String workerId) {
        entityManager.createNativeQuery("""
                UPDATE work_sessions
                SET coverage_claimed_by = NULL, coverage_claimed_until = NULL
                WHERE id = :sessionId AND coverage_claimed_by = :workerId
                """).setParameter("sessionId", sessionId).setParameter("workerId", workerId).executeUpdate();
    }

    public void markCoverageRecalculated(UUID sessionId, String workerId, long claimedGeneration, Instant at) {
        entityManager.createNativeQuery("""
                UPDATE work_sessions
                SET coverage_recalc_requested_at = CASE
                        WHEN coverage_recalc_generation = :claimedGeneration THEN NULL
                        ELSE coverage_recalc_requested_at
                    END,
                    coverage_recalculated_at = :at,
                    coverage_claimed_by = NULL,
                    coverage_claimed_until = NULL
                WHERE id = :sessionId AND coverage_claimed_by = :workerId
                """).setParameter("sessionId", sessionId).setParameter("workerId", workerId)
            .setParameter("claimedGeneration", claimedGeneration).setParameter("at", at).executeUpdate();
    }

    public void markImmediateCoverageRecalculated(UUID sessionId, long claimedGeneration, Instant at) {
        entityManager.createNativeQuery("""
                UPDATE work_sessions
                SET coverage_recalc_requested_at = CASE
                        WHEN coverage_recalc_generation = :claimedGeneration THEN NULL
                        ELSE coverage_recalc_requested_at
                    END,
                    coverage_recalculated_at = :at,
                    coverage_claimed_by = NULL,
                    coverage_claimed_until = NULL
                WHERE id = :sessionId
                """).setParameter("sessionId", sessionId).setParameter("claimedGeneration", claimedGeneration)
            .setParameter("at", at).executeUpdate();
    }
}
