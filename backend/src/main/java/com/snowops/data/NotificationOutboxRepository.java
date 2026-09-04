package com.snowops.data;

import com.snowops.common.DomainEnums.NotificationChannel;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class NotificationOutboxRepository {
    @PersistenceContext private EntityManager entityManager;

    public boolean enqueue(UUID id, UUID settlementId, UUID workSessionId, UUID operationId, UUID targetId,
                           long targetVersion, String channel, String destinationMask, String destinationCiphertext,
                           String secretCiphertext, String eventType, String payloadJson,
                           String idempotencyKey, Instant now) {
        return entityManager.createNativeQuery("""
                INSERT INTO notification_outbox(
                    id, settlement_id, work_session_id, operation_id, target_id, target_version, channel, destination,
                    destination_ciphertext, secret_ciphertext, event_type, payload_json, status,
                    attempts, next_attempt_at, created_at, idempotency_key)
                VALUES (:id, :settlementId, :workSessionId, :operationId, :targetId, :targetVersion, :channel, :destination,
                    :destinationCiphertext, :secretCiphertext, :eventType, :payloadJson, 'PENDING',
                    0, :now, :now, :idempotencyKey)
                ON CONFLICT (idempotency_key) WHERE idempotency_key IS NOT NULL DO NOTHING
                """).setParameter("id", id).setParameter("settlementId", settlementId)
            .setParameter("workSessionId", workSessionId).setParameter("operationId", operationId)
            .setParameter("targetId", targetId).setParameter("targetVersion", targetVersion)
            .setParameter("channel", channel).setParameter("destination", destinationMask)
            .setParameter("destinationCiphertext", destinationCiphertext)
            .setParameter("secretCiphertext", secretCiphertext).setParameter("eventType", eventType)
            .setParameter("payloadJson", payloadJson).setParameter("idempotencyKey", idempotencyKey)
            .setParameter("now", now).executeUpdate() > 0;
    }

    public boolean enqueueFailedTarget(UUID id, UUID settlementId, UUID workSessionId, UUID operationId,
                                       UUID targetId, long targetVersion, String channel, String destinationMask,
                                       String eventType, String payloadJson, String error,
                                       String idempotencyKey, Instant now) {
        return entityManager.createNativeQuery("""
                INSERT INTO notification_outbox(
                    id, settlement_id, work_session_id, operation_id, target_id, target_version, channel, destination,
                    event_type, payload_json, status, attempts, next_attempt_at, last_error,
                    dead_lettered_at, dead_letter_reason, created_at, idempotency_key)
                VALUES (:id, :settlementId, :workSessionId, :operationId, :targetId, :targetVersion, :channel, :destination,
                    :eventType, :payloadJson, 'FAILED', 1, :now, :error, :now, :error, :now, :idempotencyKey)
                ON CONFLICT (idempotency_key) WHERE idempotency_key IS NOT NULL DO NOTHING
                """).setParameter("id", id).setParameter("settlementId", settlementId)
            .setParameter("workSessionId", workSessionId).setParameter("operationId", operationId)
            .setParameter("targetId", targetId).setParameter("targetVersion", targetVersion)
            .setParameter("channel", channel).setParameter("destination", destinationMask)
            .setParameter("eventType", eventType).setParameter("payloadJson", payloadJson).setParameter("error", error)
            .setParameter("idempotencyKey", idempotencyKey).setParameter("now", now).executeUpdate() > 0;
    }

    public List<UUID> claimDue(Instant now, int limit, String workerId, Instant leaseUntil) {
        @SuppressWarnings("unchecked")
        List<UUID> ids = entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT n.id FROM notification_outbox n
                    JOIN settlement_notification_targets t ON t.id = n.target_id
                    WHERE n.status IN ('PENDING','RETRY','SENDING') AND n.next_attempt_at <= :now
                      AND (n.claimed_until IS NULL OR n.claimed_until < :now)
                      AND t.enabled = true AND t.version = n.target_version
                    ORDER BY n.created_at
                    FOR UPDATE OF n SKIP LOCKED
                    LIMIT :limit
                )
                UPDATE notification_outbox n
                SET status = 'SENDING', send_started_at = :now,
                    claimed_by = :workerId, claimed_until = :leaseUntil
                FROM candidates c WHERE n.id = c.id
                RETURNING n.id
                """).setParameter("now", now).setParameter("limit", limit)
            .setParameter("workerId", workerId).setParameter("leaseUntil", leaseUntil).getResultList();
        return ids;
    }

    public Optional<Delivery> claimedDelivery(UUID id, String workerId, Instant now) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT n.id, n.target_id, n.target_version, n.channel, n.destination,
                       n.destination_ciphertext, n.secret_ciphertext, n.event_type, n.payload_json
                FROM notification_outbox n
                JOIN settlement_notification_targets t ON t.id = n.target_id
                WHERE n.id = :id AND n.claimed_by = :workerId AND n.claimed_until > :now
                  AND n.status = 'SENDING' AND t.enabled = true AND t.version = n.target_version
                """).setParameter("id", id).setParameter("workerId", workerId)
            .setParameter("now", now).getResultList();
        if (rows.isEmpty()) return Optional.empty();
        Object[] row = rows.get(0);
        return Optional.of(new Delivery((UUID) row[0], (UUID) row[1], ((Number) row[2]).longValue(),
            NotificationChannel.valueOf((String) row[3]), (String) row[4], (String) row[5],
            (String) row[6], (String) row[7], (String) row[8]));
    }

    public void cancelStaleClaim(UUID id, String workerId, Instant now) {
        entityManager.createNativeQuery("""
                UPDATE notification_outbox n
                SET status = 'CANCELLED', cancelled_at = :now,
                    cancelled_reason = 'TARGET_DISABLED_OR_CHANGED_BEFORE_SEND',
                    last_error = COALESCE(last_error, 'Получатель отключён или изменён до отправки'),
                    claimed_by = NULL, claimed_until = NULL, send_started_at = NULL
                WHERE n.id = :id AND n.claimed_by = :workerId AND n.status = 'SENDING'
                  AND NOT EXISTS (
                    SELECT 1 FROM settlement_notification_targets t
                    WHERE t.id = n.target_id AND t.enabled = true AND t.version = n.target_version
                  )
                """).setParameter("id", id).setParameter("workerId", workerId)
            .setParameter("now", now).executeUpdate();
    }

    public boolean markDelivered(UUID id, String workerId, Instant deliveredAt) {
        return entityManager.createNativeQuery("""
                UPDATE notification_outbox
                SET status = 'DELIVERED', delivered_at = :deliveredAt, last_error = NULL,
                    claimed_by = NULL, claimed_until = NULL, send_started_at = NULL
                WHERE id = :id AND claimed_by = :workerId AND status = 'SENDING'
                """).setParameter("id", id).setParameter("workerId", workerId)
            .setParameter("deliveredAt", deliveredAt).executeUpdate() > 0;
    }

    public boolean markFailedAttempt(UUID id, String workerId, String error, int maxAttempts, Instant now) {
        return entityManager.createNativeQuery("""
                UPDATE notification_outbox
                SET attempts = attempts + 1, last_error = :error,
                    status = CASE WHEN attempts + 1 >= :maxAttempts THEN 'FAILED' ELSE 'RETRY' END,
                    dead_lettered_at = CASE WHEN attempts + 1 >= :maxAttempts THEN :now ELSE dead_lettered_at END,
                    dead_letter_reason = CASE WHEN attempts + 1 >= :maxAttempts THEN :error ELSE dead_letter_reason END,
                    next_attempt_at = CASE WHEN attempts + 1 >= :maxAttempts THEN next_attempt_at
                        ELSE :now + make_interval(secs => LEAST(3600,
                            (15 * power(2, LEAST(attempts + 1, 8)))::integer)) END,
                    claimed_by = NULL, claimed_until = NULL, send_started_at = NULL
                WHERE id = :id AND claimed_by = :workerId AND status = 'SENDING'
                """).setParameter("id", id).setParameter("workerId", workerId)
            .setParameter("error", error).setParameter("maxAttempts", maxAttempts)
            .setParameter("now", now).executeUpdate() > 0;
    }

    public int purgeTerminalBefore(Instant cutoff, int limit) {
        return entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT id FROM notification_outbox
                    WHERE status IN ('DELIVERED','CANCELLED') AND created_at < :cutoff
                    ORDER BY created_at, id
                    LIMIT :limit
                )
                DELETE FROM notification_outbox outbox
                USING candidates WHERE outbox.id = candidates.id
                """).setParameter("cutoff", cutoff).setParameter("limit", limit).executeUpdate();
    }

    public int redactFailedBefore(Instant cutoff, Instant now, int limit) {
        return entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT id FROM notification_outbox
                    WHERE status = 'FAILED' AND created_at < :cutoff AND payload_redacted_at IS NULL
                    ORDER BY created_at, id
                    LIMIT :limit
                )
                UPDATE notification_outbox outbox
                SET payload_json = '{"redacted":true}', payload_redacted_at = :now,
                    destination_ciphertext = NULL, secret_ciphertext = NULL
                FROM candidates WHERE outbox.id = candidates.id
                """).setParameter("cutoff", cutoff).setParameter("now", now)
            .setParameter("limit", limit).executeUpdate();
    }

    public int purgeRedactedFailedBefore(Instant cutoff, int limit) {
        return entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT id FROM notification_outbox
                    WHERE status = 'FAILED' AND payload_redacted_at IS NOT NULL AND payload_redacted_at < :cutoff
                    ORDER BY payload_redacted_at, id LIMIT :limit
                )
                DELETE FROM notification_outbox outbox USING candidates WHERE outbox.id = candidates.id
                """).setParameter("cutoff", cutoff).setParameter("limit", limit).executeUpdate();
    }

    public record Delivery(UUID id, UUID targetId, long targetVersion, NotificationChannel channel,
                           String destinationMask, String destinationCiphertext, String secretCiphertext,
                           String eventType, String payloadJson) {}
}
