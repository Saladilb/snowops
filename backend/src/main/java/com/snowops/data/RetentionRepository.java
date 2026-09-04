package com.snowops.data;

import com.snowops.model.EvidenceMedia;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class RetentionRepository {
    @PersistenceContext
    private EntityManager entityManager;

    @SuppressWarnings("unchecked")
    public List<EvidenceMedia> claimExpiredEvidence(Instant now, int limit) {
        // Evidence expiry is a multi-instance scheduled job. Lock only the selected
        // rows and skip rows already owned by another backend so the same file is
        // never queued for deletion twice in competing transactions.
        List<UUID> ids = entityManager.createNativeQuery("""
                SELECT id FROM evidence_media
                WHERE expires_at <= :now AND status <> 'EXPIRED'
                ORDER BY expires_at
                FOR UPDATE SKIP LOCKED
                LIMIT :limit
                """)
            .setParameter("now", now).setParameter("limit", limit).getResultList();
        return ids.stream().map(id -> entityManager.find(EvidenceMedia.class, id)).toList();
    }

    @SuppressWarnings("unchecked")
    public List<RetentionBatch> deleteExpiredGpsPoints(Instant now, int limit) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                WITH expired AS (
                    SELECT p.id, w.settlement_id
                    FROM gps_points p
                    JOIN work_sessions w ON w.id = p.work_session_id
                    JOIN settlements s ON s.id = w.settlement_id
                    WHERE w.status IN ('PUBLISHED', 'CANCELLED')
                      AND p.created_at < (:now - (s.gps_retention_days || ' days')::interval)
                    ORDER BY p.created_at
                    FOR UPDATE OF p SKIP LOCKED
                    LIMIT :limit
                ), deleted AS (
                    DELETE FROM gps_points p USING expired
                    WHERE p.id = expired.id
                    RETURNING expired.settlement_id
                )
                SELECT settlement_id, count(*) FROM deleted GROUP BY settlement_id
                """)
            .setParameter("now", now).setParameter("limit", limit).getResultList();
        return rows.stream().map(row -> new RetentionBatch((UUID) row[0], ((Number) row[1]).intValue())).toList();
    }

    public record RetentionBatch(UUID settlementId, int deletedPoints) {}
}
