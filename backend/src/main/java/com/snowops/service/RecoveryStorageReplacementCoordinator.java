package com.snowops.service;

import com.snowops.data.RecoveryStorageReplacementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** Finalizes storage I/O first and promotes the package pointer only after READY is durable. */
@Service
public class RecoveryStorageReplacementCoordinator {
    private static final Logger log = LoggerFactory.getLogger(RecoveryStorageReplacementCoordinator.class);
    private final RecoveryStorageReplacementRepository replacements;
    private final RecoveryStorageReplacementService service;
    private final MediaStorageFinalizer storageFinalizer;
    private final int batchSize;

    public RecoveryStorageReplacementCoordinator(RecoveryStorageReplacementRepository replacements,
                                                 RecoveryStorageReplacementService service,
                                                 MediaStorageFinalizer storageFinalizer,
                                                 @Value("${snowops.recovery.replacement-promotion-batch-size:100}") int batchSize) {
        this.replacements = replacements;
        this.service = service;
        this.storageFinalizer = storageFinalizer;
        this.batchSize = Math.max(1, Math.min(1000, batchSize));
    }

    public void finalizeAndPromote(UUID replacementId, UUID storageObjectId, UUID supersededStorageObjectId) {
        if (supersededStorageObjectId != null) storageFinalizer.requestDeleteObject(supersededStorageObjectId);
        try {
            storageFinalizer.finalizeObject(storageObjectId);
            promoteAndCleanup(replacementId);
        } catch (RuntimeException exception) {
            // Both the media reconciler and the scheduled promotion pass are restart-safe.
            log.warn("Recovery replacement {} was deferred to reconciliation", replacementId, exception);
        }
    }

    @Scheduled(fixedDelayString = "${snowops.recovery.replacement-promotion-delay-ms:60000}",
        initialDelayString = "${snowops.recovery.replacement-promotion-initial-delay-ms:90000}")
    public void reconcilePromotions() {
        for (UUID id : replacements.promotableIds(batchSize)) {
            try { promoteAndCleanup(id); }
            catch (RuntimeException exception) {
                log.warn("Recovery replacement {} promotion failed; it remains retryable", id, exception);
            }
        }
    }

    private void promoteAndCleanup(UUID replacementId) {
        RecoveryStorageReplacementService.Promotion promotion = service.promote(replacementId);
        if (promotion.obsoleteStorageObjectId() != null) {
            storageFinalizer.requestDeleteObject(promotion.obsoleteStorageObjectId());
        }
        if (promotion.disposableReplacementObjectId() != null) {
            storageFinalizer.requestDeleteObject(promotion.disposableReplacementObjectId());
        }
    }
}
