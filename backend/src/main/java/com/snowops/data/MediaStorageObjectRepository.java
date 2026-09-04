package com.snowops.data;

import com.snowops.common.DomainEnums.StorageObjectStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Repository
public class MediaStorageObjectRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public Set<String> stagingKeys() {
        return entityManager.createQuery("""
                select s.storageKey from MediaStorageObject s where s.status = :status
                """, String.class)
            .setParameter("status", StorageObjectStatus.STAGING)
            .getResultStream().collect(Collectors.toUnmodifiableSet());
    }

    public int markUnreferencedReadyForDeletion(Instant cutoff, Instant requestedAt, int limit) {
        return entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT object.id FROM media_storage_objects object
                    WHERE object.status = 'READY' AND object.finalized_at < :cutoff
                      AND NOT EXISTS (SELECT 1 FROM evidence_media evidence WHERE evidence.storage_object_id = object.id)
                      AND NOT EXISTS (SELECT 1 FROM recovery_packages recovery WHERE recovery.storage_object_id = object.id)
                      AND NOT EXISTS (SELECT 1 FROM resident_issues issue WHERE issue.photo_storage_object_id = object.id)
                      AND NOT EXISTS (
                          SELECT 1 FROM recovery_storage_replacements replacement
                          WHERE replacement.replacement_storage_object_id = object.id AND replacement.status = 'PENDING'
                      )
                    ORDER BY object.finalized_at, object.id LIMIT :limit
                )
                UPDATE media_storage_objects object
                SET status = 'DELETE_PENDING', delete_requested_at = :requestedAt,
                    claimed_by = NULL, claimed_until = NULL, last_error = NULL,
                    next_attempt_at = :requestedAt
                FROM candidates WHERE object.id = candidates.id
                """).setParameter("cutoff", cutoff).setParameter("requestedAt", requestedAt)
            .setParameter("limit", limit).executeUpdate();
    }

    public Optional<StorageWork> claimSpecific(UUID id, StorageObjectStatus status, String workerId, Instant leaseUntil) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                UPDATE media_storage_objects
                SET claimed_by = :workerId,
                    claimed_until = :leaseUntil,
                    attempts = attempts + 1
                WHERE id = :id
                  AND status = :status
                  AND next_attempt_at <= now()
                  AND (claimed_until IS NULL OR claimed_until < now())
                RETURNING id, storage_key, storage_backend, status, attempts, expected_sha256, expected_size_bytes
                """)
            .setParameter("id", id).setParameter("status", status.name())
            .setParameter("workerId", workerId).setParameter("leaseUntil", leaseUntil)
            .getResultList();
        return rows.stream().findFirst().map(this::work);
    }

    public boolean requestDelete(UUID id, Instant requestedAt) {
        return entityManager.createNativeQuery("""
                UPDATE media_storage_objects
                SET status = 'DELETE_PENDING', delete_requested_at = :requestedAt,
                    claimed_by = NULL, claimed_until = NULL, last_error = NULL,
                    next_attempt_at = :requestedAt
                WHERE id = :id AND status NOT IN ('DELETE_PENDING','DELETED')
                """)
            .setParameter("id", id).setParameter("requestedAt", requestedAt).executeUpdate() == 1;
    }

    public Optional<StorageWork> claimNext(StorageObjectStatus status, String workerId, Instant leaseUntil) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                WITH candidate AS (
                    SELECT id FROM media_storage_objects
                    WHERE status = :status
                      AND next_attempt_at <= now()
                      AND (claimed_until IS NULL OR claimed_until < now())
                    ORDER BY next_attempt_at, created_at
                    FOR UPDATE SKIP LOCKED
                    LIMIT 1
                )
                UPDATE media_storage_objects s
                SET claimed_by = :workerId,
                    claimed_until = :leaseUntil,
                    attempts = attempts + 1
                FROM candidate c
                WHERE s.id = c.id
                RETURNING s.id, s.storage_key, s.storage_backend, s.status, s.attempts, s.expected_sha256, s.expected_size_bytes
                """)
            .setParameter("status", status.name()).setParameter("workerId", workerId)
            .setParameter("leaseUntil", leaseUntil).getResultList();
        return rows.stream().findFirst().map(this::work);
    }

    public boolean complete(StorageWork work, String workerId, Instant completedAt) {
        StorageObjectStatus completedStatus = work.status() == StorageObjectStatus.STAGING
            ? StorageObjectStatus.READY : StorageObjectStatus.DELETED;
        String timestampColumn = completedStatus == StorageObjectStatus.READY ? "finalized_at" : "deleted_at";
        String sql = "UPDATE media_storage_objects SET status = :completedStatus, " + timestampColumn + " = :completedAt, "
            + "claimed_by = NULL, claimed_until = NULL, last_error = NULL, next_attempt_at = :completedAt "
            + "WHERE id = :id AND status = :expectedStatus AND claimed_by = :workerId";
        int updated = entityManager.createNativeQuery(sql)
            .setParameter("completedStatus", completedStatus.name()).setParameter("completedAt", completedAt)
            .setParameter("id", work.id()).setParameter("expectedStatus", work.status().name())
            .setParameter("workerId", workerId).executeUpdate();
        return updated == 1;
    }

    public void fail(StorageWork work, String workerId, String error, Instant retryAt) {
        entityManager.createNativeQuery("""
                UPDATE media_storage_objects
                SET claimed_by = NULL,
                    claimed_until = NULL,
                    last_error = :error,
                    next_attempt_at = :retryAt
                WHERE id = :id AND status = :expectedStatus AND claimed_by = :workerId
                """)
            .setParameter("error", error).setParameter("retryAt", retryAt)
            .setParameter("id", work.id()).setParameter("expectedStatus", work.status().name())
            .setParameter("workerId", workerId).executeUpdate();
    }

    private StorageWork work(Object[] row) {
        return new StorageWork((UUID) row[0], String.valueOf(row[1]), String.valueOf(row[2]),
            StorageObjectStatus.valueOf(String.valueOf(row[3])), ((Number) row[4]).intValue(),
            row[5] == null ? null : String.valueOf(row[5]), row[6] == null ? null : ((Number) row[6]).longValue());
    }

    public record StorageWork(UUID id, String storageKey, String storageBackend,
                              StorageObjectStatus status, int attempts, String expectedSha256, Long expectedSizeBytes) {}
}
