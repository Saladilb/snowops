package com.snowops.data;

import com.snowops.common.DomainEnums.RecoveryReplacementStatus;
import com.snowops.common.DomainException;
import com.snowops.model.RecoveryStorageReplacement;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Repository
public class RecoveryStorageReplacementRepository {
    @PersistenceContext private EntityManager entityManager;

    public Optional<RecoveryStorageReplacement> activeForPackage(UUID packageId) {
        return entityManager.createQuery("""
                select replacement from RecoveryStorageReplacement replacement
                join fetch replacement.replacementStorageObject
                left join fetch replacement.previousStorageObject
                where replacement.recoveryPackage.id = :packageId and replacement.status = :status
                """, RecoveryStorageReplacement.class)
            .setParameter("packageId", packageId)
            .setParameter("status", RecoveryReplacementStatus.PENDING)
            .getResultStream().findFirst();
    }


    public Map<UUID, RecoveryStorageReplacement> activeForPackages(Collection<UUID> packageIds) {
        if (packageIds == null || packageIds.isEmpty()) return Map.of();
        return entityManager.createQuery("""
                select replacement from RecoveryStorageReplacement replacement
                join fetch replacement.replacementStorageObject
                left join fetch replacement.previousStorageObject
                where replacement.recoveryPackage.id in :packageIds and replacement.status = :status
                """, RecoveryStorageReplacement.class)
            .setParameter("packageIds", packageIds)
            .setParameter("status", RecoveryReplacementStatus.PENDING)
            .getResultList().stream().collect(Collectors.toUnmodifiableMap(
                replacement -> replacement.getRecoveryPackage().getId(), Function.identity()));
    }

    public Optional<RecoveryStorageReplacement> activeForPackageForUpdate(UUID packageId) {
        return entityManager.createQuery("""
                select replacement from RecoveryStorageReplacement replacement
                where replacement.recoveryPackage.id = :packageId and replacement.status = :status
                """, RecoveryStorageReplacement.class)
            .setParameter("packageId", packageId)
            .setParameter("status", RecoveryReplacementStatus.PENDING)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getResultStream().findFirst();
    }

    public Optional<UUID> packageId(UUID id) {
        return entityManager.createQuery("""
                select replacement.recoveryPackage.id from RecoveryStorageReplacement replacement
                where replacement.id = :id
                """, UUID.class)
            .setParameter("id", id).getResultStream().findFirst();
    }

    public RecoveryStorageReplacement requireForUpdate(UUID id) {
        RecoveryStorageReplacement value = entityManager.find(
            RecoveryStorageReplacement.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) {
            throw DomainException.notFound("RECOVERY_REPLACEMENT_NOT_FOUND",
                "Операция замены recovery-хранилища не найдена.");
        }
        return value;
    }

    public List<UUID> promotableIds(int limit) {
        @SuppressWarnings("unchecked")
        List<UUID> ids = entityManager.createNativeQuery("""
                SELECT replacement.id
                FROM recovery_storage_replacements replacement
                JOIN media_storage_objects object ON object.id = replacement.replacement_storage_object_id
                WHERE replacement.status = 'PENDING' AND object.status = 'READY'
                ORDER BY replacement.initiated_at, replacement.id
                LIMIT :limit
                """).setParameter("limit", limit).getResultList();
        return ids;
    }

    public RecoveryStorageReplacement save(RecoveryStorageReplacement value) {
        if (value.getId() == null) entityManager.persist(value);
        return value;
    }

    public void flush() { entityManager.flush(); }
}
