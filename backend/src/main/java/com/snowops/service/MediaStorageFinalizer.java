package com.snowops.service;

import com.snowops.common.DomainEnums.StorageObjectStatus;
import com.snowops.data.MediaStorageObjectRepository;
import com.snowops.data.MediaStorageObjectRepository.StorageWork;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class MediaStorageFinalizer {
    private static final Logger log = LoggerFactory.getLogger(MediaStorageFinalizer.class);
    private final MediaStorageObjectRepository objects;
    private final MediaStorageService storage;
    private final TransactionTemplate requiresNew;
    private final String workerId = "media-" + UUID.randomUUID();
    private final int batchSize;
    private final long claimLeaseSeconds;

    public MediaStorageFinalizer(MediaStorageObjectRepository objects, MediaStorageService storage,
                                 PlatformTransactionManager transactionManager,
                                 @Value("${snowops.media.reconciliation-batch-size:100}") int batchSize,
                                 @Value("${snowops.media.storage-claim-lease-seconds:120}") long claimLeaseSeconds) {
        this.objects = objects;
        this.storage = storage;
        this.batchSize = Math.max(1, batchSize);
        this.claimLeaseSeconds = Math.max(180, claimLeaseSeconds);
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void finalizeObject(UUID objectId) {
        claimSpecific(objectId, StorageObjectStatus.STAGING).ifPresent(this::execute);
    }

    public void deleteObject(UUID objectId) {
        claimSpecific(objectId, StorageObjectStatus.DELETE_PENDING).ifPresent(this::execute);
    }

    /** Marks an existing object for deletion only after its replacement has been finalized. */
    public void requestDeleteObject(UUID objectId) {
        Boolean requested = requiresNew.execute(transaction -> objects.requestDelete(objectId, Instant.now()));
        if (Boolean.TRUE.equals(requested)) deleteObject(objectId);
    }

    @Scheduled(fixedDelayString = "${snowops.media.reconciliation-delay-ms:300000}",
        initialDelayString = "${snowops.media.reconciliation-initial-delay-ms:90000}")
    public void reconcile() {
        process(StorageObjectStatus.STAGING);
        requiresNew.executeWithoutResult(transaction -> objects.markUnreferencedReadyForDeletion(
            Instant.now().minus(Duration.ofHours(24)), Instant.now(), batchSize));
        process(StorageObjectStatus.DELETE_PENDING);
        try {
            int count = storage.cleanupOrphanStaging(Instant.now().minus(Duration.ofHours(24)), 200, objects.stagingKeys());
            if (count > 0) log.info("Removed {} orphan staging media files", count);
        } catch (RuntimeException exception) {
            log.warn("Could not reconcile orphan staging files", exception);
        }
    }

    private void process(StorageObjectStatus status) {
        for (int index = 0; index < batchSize; index++) {
            Optional<StorageWork> work = requiresNew.execute(transaction ->
                objects.claimNext(status, workerId, Instant.now().plusSeconds(claimLeaseSeconds)));
            if (work == null || work.isEmpty()) return;
            try {
                execute(work.get());
            } catch (RuntimeException exception) {
                // Failure state/backoff was already persisted by execute(). Continue with
                // other independent objects instead of blocking the whole reconciliation batch.
                log.warn("Media reconciliation item {} failed; continuing batch", work.get().id(), exception);
            }
        }
    }

    private Optional<StorageWork> claimSpecific(UUID objectId, StorageObjectStatus status) {
        Optional<StorageWork> result = requiresNew.execute(transaction ->
            objects.claimSpecific(objectId, status, workerId, Instant.now().plusSeconds(claimLeaseSeconds)));
        return result == null ? Optional.empty() : result;
    }

    /** Remote/local storage I/O intentionally runs without an open database transaction. */
    private void execute(StorageWork work) {
        try {
            if (work.status() == StorageObjectStatus.STAGING) {
                if (work.expectedSizeBytes() == null || work.expectedSha256() == null) {
                    throw new IllegalStateException("Storage object integrity metadata is missing");
                }
                storage.finalizeStaged(work.storageKey(), work.storageBackend(),
                    work.expectedSizeBytes(), work.expectedSha256());
            } else if (work.status() == StorageObjectStatus.DELETE_PENDING) {
                storage.delete(work.storageKey(), work.storageBackend());
            } else {
                return;
            }
            Boolean completed = requiresNew.execute(transaction -> objects.complete(work, workerId, Instant.now()));
            if (!Boolean.TRUE.equals(completed)) {
                log.warn("Media storage lease was lost before completion for {}", work.id());
            }
        } catch (RuntimeException exception) {
            persistFailure(work, exception);
            throw exception;
        }
    }

    private void persistFailure(StorageWork work, RuntimeException exception) {
        try {
            Instant retryAt = Instant.now().plusSeconds(backoffSeconds(work.attempts()));
            requiresNew.executeWithoutResult(transaction ->
                objects.fail(work, workerId, limit(exception.getMessage()), retryAt));
        } catch (RuntimeException persistenceFailure) {
            log.warn("Could not persist media storage failure for {}", work.id(), persistenceFailure);
        }
    }

    private long backoffSeconds(int attempts) {
        return Math.min(3600, 30L * (1L << Math.min(6, Math.max(0, attempts - 1))));
    }

    private String limit(String value) {
        if (value == null) return "Unknown storage error";
        return value.length() <= 2000 ? value : value.substring(0, 2000);
    }
}
