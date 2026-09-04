package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.StorageObjectStatus;
import com.snowops.data.RecoveryPackageRepository;
import com.snowops.data.RecoveryStorageReplacementRepository;
import com.snowops.model.MediaStorageObject;
import com.snowops.model.RecoveryPackage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RecoveryRetentionService {
    private static final Logger log = LoggerFactory.getLogger(RecoveryRetentionService.class);
    private final RecoveryPackageRepository packages;
    private final RecoveryStorageReplacementRepository replacements;
    private final MediaStorageFinalizer storageFinalizer;
    private final AuditService audit;
    private final SnowOpsTime time;
    private final TransactionTemplate requiresNew;
    private final int batchSize;

    public RecoveryRetentionService(RecoveryPackageRepository packages,
                                    RecoveryStorageReplacementRepository replacements,
                                    MediaStorageFinalizer storageFinalizer,
                                    AuditService audit, SnowOpsTime time,
                                    PlatformTransactionManager transactionManager,
                                    @Value("${snowops.recovery.retention-batch-size:50}") int batchSize) {
        this.packages = packages;
        this.replacements = replacements;
        this.storageFinalizer = storageFinalizer;
        this.audit = audit;
        this.time = time;
        this.batchSize = Math.max(1, Math.min(500, batchSize));
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(cron = "${snowops.recovery.retention-cron:0 41 3 * * *}")
    public void purgeExpired() {
        Instant now = time.now();
        List<UUID> ids = requiresNew.execute(tx -> packages.expiredIds(now, batchSize));
        if (ids == null) return;
        for (UUID id : ids) {
            try {
                UUID storageObjectId = requiresNew.execute(tx -> markPurged(id, now));
                if (storageObjectId != null) storageFinalizer.deleteObject(storageObjectId);
            } catch (RuntimeException exception) {
                log.warn("Could not purge recovery package {}", id, exception);
            }
        }
    }

    private UUID markPurged(UUID id, Instant now) {
        RecoveryPackage value = packages.requireForUpdate(id);
        Instant deadline = value.getStatus() == com.snowops.common.DomainEnums.RecoveryPackageStatus.QUARANTINED
            ? value.getHardExpireAt() : value.getContentExpiresAt();
        if (value.getPurgedAt() != null || value.isLegalHold() || deadline == null || deadline.isAfter(now)
            || replacements.activeForPackage(value.getId()).isPresent()) return null;
        MediaStorageObject storageObject = value.getStorageObject();
        UUID objectId = null;
        if (storageObject != null) {
            objectId = storageObject.getId();
            storageObject.setStatus(StorageObjectStatus.DELETE_PENDING);
            storageObject.setDeleteRequestedAt(now);
            storageObject.setNextAttemptAt(now);
        }
        value.setPayloadCiphertext(null);
        value.setStorageObject(null);
        value.setStorageKey(null);
        value.setStorageBackend(null);
        value.setPurgedAt(now);
        value.setPurgedBy("retention-worker");
        boolean unresolved = value.getStatus() == com.snowops.common.DomainEnums.RecoveryPackageStatus.QUARANTINED;
        value.setPurgeReason(unresolved ? "UNRESOLVED_QUARANTINE_HARD_EXPIRED" : "CONTENT_RETENTION_EXPIRED");
        packages.flush();
        audit.workSession(value.getWorkSession(), unresolved ? AuditEventType.RECOVERY_QUARANTINE_EXPIRED : AuditEventType.RECOVERY_PACKAGE_PURGED,
            "retention-worker", "SYSTEM", unresolved
                ? "Неразобранное содержимое recovery-пакета удалено после предельного срока карантина; метаданные сохранены."
                : "Содержимое recovery-пакета удалено по сроку хранения.");
        return objectId;
    }
}
