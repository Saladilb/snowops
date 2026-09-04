package com.snowops.data;

import com.snowops.common.DomainEnums.NotificationStatus;
import com.snowops.common.DomainException;
import com.snowops.model.SettlementNotificationTarget;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class NotificationSettingsRepository {
    @PersistenceContext private EntityManager entityManager;

    public List<SettlementNotificationTarget> targets(UUID settlementId) {
        return entityManager.createQuery("""
                select t from SettlementNotificationTarget t
                where t.settlement.id = :settlementId
                order by t.enabled desc, t.channel, t.name
                """, SettlementNotificationTarget.class)
            .setParameter("settlementId", settlementId).getResultList();
    }

    public List<UUID> enabledTargetIds(UUID settlementId) {
        return entityManager.createQuery("""
                select t.id from SettlementNotificationTarget t
                where t.settlement.id = :settlementId and t.enabled = true
                order by t.channel, t.name, t.id
                """, UUID.class)
            .setParameter("settlementId", settlementId).getResultList();
    }

    /** Share-locks the exact target snapshot used to create an outbox row. */
    public Optional<SettlementNotificationTarget> enabledForFanoutForShare(UUID id, UUID settlementId) {
        return entityManager.createQuery("""
                select t from SettlementNotificationTarget t
                where t.id = :id and t.settlement.id = :settlementId and t.enabled = true
                """, SettlementNotificationTarget.class)
            .setParameter("id", id).setParameter("settlementId", settlementId)
            .setLockMode(LockModeType.PESSIMISTIC_READ)
            .getResultStream().findFirst();
    }

    public SettlementNotificationTarget requireForUpdate(UUID id) {
        SettlementNotificationTarget value = entityManager.find(
            SettlementNotificationTarget.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) {
            throw DomainException.notFound("NOTIFICATION_TARGET_NOT_FOUND", "Получатель уведомлений не найден.");
        }
        return value;
    }

    public SettlementNotificationTarget save(SettlementNotificationTarget value) {
        if (value.getId() == null) entityManager.persist(value);
        return value;
    }

    public int cancelPendingForTarget(UUID targetId, String reason, Instant now) {
        return entityManager.createNativeQuery("""
                UPDATE notification_outbox
                SET status = 'CANCELLED', cancelled_at = :now, cancelled_reason = :reason,
                    claimed_by = NULL, claimed_until = NULL, send_started_at = NULL,
                    last_error = COALESCE(last_error, :reason)
                WHERE target_id = :targetId AND status IN ('PENDING','RETRY','SENDING')
                """)
            .setParameter("targetId", targetId).setParameter("reason", reason)
            .setParameter("now", now).executeUpdate();
    }

    public DeliveryCounts deliveryCounts(UUID settlementId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT status, count(*) FROM notification_outbox
                WHERE settlement_id = :settlementId GROUP BY status
                """).setParameter("settlementId", settlementId).getResultList();
        long pending = 0, retry = 0, sending = 0, failed = 0, delivered = 0, cancelled = 0;
        for (Object[] row : rows) {
            long count = ((Number) row[1]).longValue();
            switch (String.valueOf(row[0])) {
                case "PENDING" -> pending = count;
                case "RETRY" -> retry = count;
                case "SENDING" -> sending = count;
                case "FAILED" -> failed = count;
                case "DELIVERED" -> delivered = count;
                case "CANCELLED" -> cancelled = count;
                default -> { }
            }
        }
        return new DeliveryCounts(pending, retry, sending, failed, delivered, cancelled);
    }

    public List<DeliveryRow> deliveries(UUID settlementId, NotificationStatus status, int limit) {
        String sql = """
                SELECT id, settlement_id, target_id, channel, destination, event_type, status, attempts,
                       next_attempt_at, send_started_at, delivered_at, last_error, cancelled_at, cancelled_reason, created_at,
                       payload_redacted_at IS NOT NULL, payload_redacted_at,
                       dead_lettered_at, dead_letter_reason, replayed_from_id, replay_sequence,
                       replay_count, last_replayed_at, last_replayed_by
                FROM notification_outbox
                WHERE settlement_id = :settlementId
                """ + (status == null ? "" : " AND status = :status\n")
            + " ORDER BY created_at DESC LIMIT :limit";
        var query = entityManager.createNativeQuery(sql)
            .setParameter("settlementId", settlementId)
            .setParameter("limit", limit);
        if (status != null) query.setParameter("status", status.name());
        @SuppressWarnings("unchecked")
        List<Object[]> rows = query.getResultList();
        return rows.stream().map(row -> new DeliveryRow(
            (UUID) row[0], (UUID) row[1], (UUID) row[2], string(row[3]), string(row[4]), string(row[5]),
            string(row[6]), ((Number) row[7]).intValue(), instant(row[8]), instant(row[9]), instant(row[10]), string(row[11]),
            instant(row[12]), string(row[13]), instant(row[14]), Boolean.TRUE.equals(row[15]), instant(row[16]),
            instant(row[17]), string(row[18]), uuid(row[19]), number(row[20]), number(row[21]), instant(row[22]), string(row[23]))).toList();
    }

    /** Reads immutable routing metadata without locking; retry later locks target first, then DLQ row. */
    public RetryCandidate retryCandidate(UUID id, UUID settlementId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT id, target_id, status, payload_redacted_at IS NOT NULL
                FROM notification_outbox
                WHERE id = :id AND settlement_id = :settlementId
                """)
            .setParameter("id", id).setParameter("settlementId", settlementId).getResultList();
        if (rows.isEmpty()) {
            throw DomainException.notFound("NOTIFICATION_DELIVERY_NOT_FOUND", "Доставка уведомления не найдена.");
        }
        Object[] row = rows.get(0);
        return new RetryCandidate((UUID) row[0], (UUID) row[1], string(row[2]), Boolean.TRUE.equals(row[3]));
    }

    /** Creates a new linked delivery and keeps the original FAILED row as immutable DLQ evidence. */
    public UUID replayWithCurrentTarget(UUID id, UUID settlementId, UUID targetId, long targetVersion,
                                        String channel, String destinationMask, String destinationCiphertext,
                                        String secretCiphertext, String actor, Instant now) {
        UUID replayId = UUID.randomUUID();
        @SuppressWarnings("unchecked")
        List<UUID> rows = entityManager.createNativeQuery("""
                WITH original AS (
                    SELECT * FROM notification_outbox
                    WHERE id = :id AND settlement_id = :settlementId AND target_id = :targetId
                      AND status = 'FAILED' AND payload_redacted_at IS NULL
                    FOR UPDATE
                ), replay AS (
                    INSERT INTO notification_outbox(
                        id, settlement_id, work_session_id, operation_id, target_id, target_version,
                        channel, destination, destination_ciphertext, secret_ciphertext,
                        event_type, payload_json, status, attempts, next_attempt_at, created_at,
                        idempotency_key, replayed_from_id, replay_sequence)
                    SELECT :replayId, original.settlement_id, original.work_session_id, original.operation_id,
                        original.target_id, :targetVersion, :channel, :destinationMask,
                        :destinationCiphertext, :secretCiphertext, original.event_type, original.payload_json,
                        'PENDING', 0, :now, :now,
                        'replay:' || original.id::text || ':' || (original.replay_count + 1),
                        original.id, original.replay_count + 1
                    FROM original
                    WHERE NOT EXISTS (
                        SELECT 1 FROM notification_outbox active_replay
                        WHERE active_replay.replayed_from_id = original.id
                          AND active_replay.status IN ('PENDING','RETRY','SENDING')
                    ) AND EXISTS (
                        SELECT 1 FROM settlement_notification_targets target
                        WHERE target.id = :targetId AND target.settlement_id = :settlementId
                          AND target.enabled = true AND target.version = :targetVersion
                    )
                    RETURNING id
                )
                UPDATE notification_outbox original
                SET replay_count = replay_count + 1, last_replayed_at = :now, last_replayed_by = :actor
                WHERE original.id = :id AND EXISTS (SELECT 1 FROM replay)
                RETURNING (SELECT id FROM replay)
                """)
            .setParameter("id", id).setParameter("settlementId", settlementId)
            .setParameter("targetId", targetId).setParameter("targetVersion", targetVersion)
            .setParameter("channel", channel).setParameter("destinationMask", destinationMask)
            .setParameter("destinationCiphertext", destinationCiphertext)
            .setParameter("secretCiphertext", secretCiphertext).setParameter("actor", actor)
            .setParameter("replayId", replayId).setParameter("now", now).getResultList();
        if (rows.isEmpty() || rows.get(0) == null) {
            throw DomainException.conflict("NOTIFICATION_RETRY_NOT_AVAILABLE",
                "Повтор доступен только для DLQ-доставки включённого получателя с сохранённым payload.");
        }
        return rows.get(0);
    }

    private String string(Object value) { return value == null ? null : String.valueOf(value); }
    private UUID uuid(Object value) { return value == null ? null : (UUID) value; }
    private int number(Object value) { return value == null ? 0 : ((Number) value).intValue(); }
    private Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant();
        if (value instanceof java.time.OffsetDateTime offset) return offset.toInstant();
        return null;
    }

    public record DeliveryCounts(long pending, long retry, long sending, long failed, long delivered, long cancelled) {
        public long total() { return pending + retry + sending + failed + delivered + cancelled; }
    }

    public record DeliveryRow(UUID id, UUID settlementId, UUID targetId, String channel,
                              String destinationMask, String eventType, String status, int attempts,
                              Instant nextAttemptAt, Instant sendStartedAt, Instant deliveredAt, String lastError,
                              Instant cancelledAt, String cancelledReason, Instant createdAt,
                              boolean payloadRedacted, Instant payloadRedactedAt,
                              Instant deadLetteredAt, String deadLetterReason, UUID replayedFromId,
                              int replaySequence, int replayCount, Instant lastReplayedAt, String lastReplayedBy) {}

    public record RetryCandidate(UUID id, UUID targetId, String status, boolean payloadRedacted) {}
}
