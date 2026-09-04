package com.snowops.data;

import com.snowops.common.DomainEnums.NotificationEventCategory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class NotificationEventRepository {
    @PersistenceContext private EntityManager entityManager;

    public boolean enqueue(UUID id, UUID settlementId, UUID workSessionId, UUID operationId,
                           String eventType, NotificationEventCategory category, String payloadJson,
                           String idempotencyKey, Instant now) {
        return entityManager.createNativeQuery("""
                INSERT INTO notification_events(
                    id, settlement_id, work_session_id, operation_id, event_type, event_category,
                    payload_json, status, attempts, next_attempt_at, idempotency_key, created_at)
                VALUES (:id, :settlementId, :workSessionId, :operationId, :eventType, :category,
                    :payload, 'PENDING', 0, :now, :key, :now)
                ON CONFLICT (idempotency_key) DO NOTHING
                """)
            .setParameter("id", id).setParameter("settlementId", settlementId)
            .setParameter("workSessionId", workSessionId).setParameter("operationId", operationId)
            .setParameter("eventType", eventType).setParameter("category", category.name())
            .setParameter("payload", payloadJson).setParameter("key", idempotencyKey)
            .setParameter("now", now).executeUpdate() > 0;
    }

    public List<UUID> claimDue(Instant now, int limit, String workerId, Instant leaseUntil) {
        @SuppressWarnings("unchecked")
        List<UUID> ids = entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT id FROM notification_events
                    WHERE status IN ('PENDING','RETRY') AND next_attempt_at <= :now
                      AND (claimed_until IS NULL OR claimed_until < :now)
                    ORDER BY created_at
                    FOR UPDATE SKIP LOCKED
                    LIMIT :limit
                )
                UPDATE notification_events e
                SET claimed_by = :workerId, claimed_until = :leaseUntil
                FROM candidates c WHERE e.id = c.id
                RETURNING e.id
                """)
            .setParameter("now", now).setParameter("limit", limit)
            .setParameter("workerId", workerId).setParameter("leaseUntil", leaseUntil)
            .getResultList();
        return ids;
    }

    public Optional<Event> claimed(UUID id, String workerId, Instant now) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT id, settlement_id, work_session_id, operation_id, event_type,
                       event_category, payload_json, attempts, created_at
                FROM notification_events
                WHERE id = :id AND claimed_by = :workerId AND claimed_until > :now
                  AND status IN ('PENDING','RETRY')
                """).setParameter("id", id).setParameter("workerId", workerId)
            .setParameter("now", now).getResultList();
        if (rows.isEmpty()) return Optional.empty();
        Object[] row = rows.get(0);
        return Optional.of(new Event((UUID) row[0], (UUID) row[1], (UUID) row[2], (UUID) row[3],
            String.valueOf(row[4]), NotificationEventCategory.valueOf(String.valueOf(row[5])),
            String.valueOf(row[6]), ((Number) row[7]).intValue(), instant(row[8])));
    }

    public boolean markExpanded(UUID id, String workerId, Instant expandedAt) {
        return entityManager.createNativeQuery("""
                UPDATE notification_events
                SET status = 'EXPANDED', expanded_at = :expandedAt, last_error = NULL,
                    claimed_by = NULL, claimed_until = NULL
                WHERE id = :id AND claimed_by = :workerId AND status IN ('PENDING','RETRY')
                """).setParameter("id", id).setParameter("workerId", workerId)
            .setParameter("expandedAt", expandedAt).executeUpdate() == 1;
    }

    public void markFailed(UUID id, String workerId, String error, int maxAttempts, Instant now) {
        entityManager.createNativeQuery("""
                UPDATE notification_events
                SET attempts = attempts + 1,
                    last_error = :error,
                    status = CASE WHEN attempts + 1 >= :maxAttempts THEN 'FAILED' ELSE 'RETRY' END,
                    dead_lettered_at = CASE WHEN attempts + 1 >= :maxAttempts THEN :now ELSE dead_lettered_at END,
                    dead_letter_reason = CASE WHEN attempts + 1 >= :maxAttempts THEN :error ELSE dead_letter_reason END,
                    next_attempt_at = CASE WHEN attempts + 1 >= :maxAttempts THEN next_attempt_at
                        ELSE :now + make_interval(secs => LEAST(3600,
                            (15 * power(2, LEAST(attempts + 1, 8)))::integer)) END,
                    claimed_by = NULL, claimed_until = NULL
                WHERE id = :id AND claimed_by = :workerId AND status IN ('PENDING','RETRY')
                """).setParameter("id", id).setParameter("workerId", workerId)
            .setParameter("error", error).setParameter("maxAttempts", maxAttempts)
            .setParameter("now", now).executeUpdate();
    }


    public int purgeExpandedBefore(Instant cutoff, int limit) {
        return entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT id FROM notification_events
                    WHERE status = 'EXPANDED' AND created_at < :cutoff
                    ORDER BY created_at, id
                    LIMIT :limit
                )
                DELETE FROM notification_events event
                USING candidates WHERE event.id = candidates.id
                """).setParameter("cutoff", cutoff).setParameter("limit", limit).executeUpdate();
    }

    public int redactFailedBefore(Instant cutoff, Instant now, int limit) {
        return entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT id FROM notification_events
                    WHERE status = 'FAILED' AND created_at < :cutoff AND payload_redacted_at IS NULL
                    ORDER BY created_at, id
                    LIMIT :limit
                )
                UPDATE notification_events event
                SET payload_json = '{"redacted":true}', payload_redacted_at = :now
                FROM candidates WHERE event.id = candidates.id
                """).setParameter("cutoff", cutoff).setParameter("now", now)
            .setParameter("limit", limit).executeUpdate();
    }

    public int purgeRedactedFailedBefore(Instant cutoff, int limit) {
        return entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT id FROM notification_events
                    WHERE status = 'FAILED' AND payload_redacted_at IS NOT NULL AND payload_redacted_at < :cutoff
                    ORDER BY payload_redacted_at, id LIMIT :limit
                )
                DELETE FROM notification_events event USING candidates WHERE event.id = candidates.id
                """).setParameter("cutoff", cutoff).setParameter("limit", limit).executeUpdate();
    }

    private Instant instant(Object value) {
        if (value instanceof Instant instant) return instant;
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant();
        return null;
    }

    public record Event(UUID id, UUID settlementId, UUID workSessionId, UUID operationId,
                        String eventType, NotificationEventCategory category,
                        String payloadJson, int attempts, Instant createdAt) {}
}
