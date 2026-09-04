package com.snowops.data;

import com.snowops.common.DomainEnums.RecoveryPackageStatus;
import com.snowops.common.DomainException;
import com.snowops.model.RecoveryPackage;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RecoveryPackageRepository {
    @PersistenceContext private EntityManager entityManager;

    public Optional<RecoveryPackage> byDigest(UUID settlementId, String sha256) {
        return entityManager.createQuery("""
                select p from RecoveryPackage p
                where p.settlement.id = :settlementId and p.payloadSha256 = :sha256
                """, RecoveryPackage.class)
            .setParameter("settlementId", settlementId).setParameter("sha256", sha256)
            .getResultStream().findFirst();
    }


    public Optional<RecoveryPackage> byDigestForUpdate(UUID settlementId, String sha256) {
        return entityManager.createQuery("""
                select p from RecoveryPackage p
                where p.settlement.id = :settlementId and p.payloadSha256 = :sha256
                """, RecoveryPackage.class)
            .setParameter("settlementId", settlementId).setParameter("sha256", sha256)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getResultStream().findFirst();
    }

    public List<RecoveryPackage> list(UUID settlementId, RecoveryPackageStatus status, int limit) {
        String jpql = "select p from RecoveryPackage p where p.settlement.id = :settlementId"
            + (status == null ? "" : " and p.status = :status") + " order by p.createdAt desc";
        var query = entityManager.createQuery(jpql, RecoveryPackage.class)
            .setParameter("settlementId", settlementId).setMaxResults(limit);
        if (status != null) query.setParameter("status", status);
        return query.getResultList();
    }

    public List<UUID> expiredIds(Instant now, int limit) {
        @SuppressWarnings("unchecked")
        List<UUID> ids = entityManager.createNativeQuery("""
                SELECT id FROM recovery_packages
                WHERE purged_at IS NULL AND legal_hold = false
                  AND NOT EXISTS (
                      SELECT 1 FROM recovery_storage_replacements replacement
                      WHERE replacement.recovery_package_id = recovery_packages.id AND replacement.status = 'PENDING'
                  )
                  AND ((status = 'QUARANTINED' AND hard_expire_at <= :now)
                    OR (status <> 'QUARANTINED' AND content_expires_at <= :now))
                ORDER BY CASE WHEN status = 'QUARANTINED' THEN hard_expire_at ELSE content_expires_at END, created_at
                LIMIT :limit
                """)
            .setParameter("now", now).setParameter("limit", limit).getResultList();
        return ids;
    }

    public RecoveryPackage require(UUID id) {
        RecoveryPackage value = entityManager.find(RecoveryPackage.class, id);
        if (value == null) throw DomainException.notFound("RECOVERY_PACKAGE_NOT_FOUND", "Recovery-пакет не найден.");
        return value;
    }

    public RecoveryPackage requireForUpdate(UUID id) {
        RecoveryPackage value = entityManager.find(RecoveryPackage.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) throw DomainException.notFound("RECOVERY_PACKAGE_NOT_FOUND", "Recovery-пакет не найден.");
        return value;
    }

    public RecoveryPackage save(RecoveryPackage value) {
        if (value.getId() == null) entityManager.persist(value);
        return value;
    }

    public void flush() { entityManager.flush(); }
}
