package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.RecoveryReplacementKind;
import com.snowops.common.DomainEnums.RecoveryReplacementStatus;
import com.snowops.common.DomainEnums.StorageObjectStatus;
import com.snowops.common.DomainException;
import com.snowops.data.RecoveryPackageRepository;
import com.snowops.data.RecoveryStorageReplacementRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.MediaStorageObject;
import com.snowops.model.RecoveryPackage;
import com.snowops.model.RecoveryStorageReplacement;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/** Coordinates the database half of a two-phase recovery-content replacement. */
@Service
public class RecoveryStorageReplacementService {
    private final RecoveryStorageReplacementRepository replacements;
    private final RecoveryPackageRepository packages;
    private final SnowOpsRepository repository;
    private final AuditService audit;
    private final SnowOpsTime time;
    private final MediaStorageService storage;

    public RecoveryStorageReplacementService(RecoveryStorageReplacementRepository replacements,
                                             RecoveryPackageRepository packages,
                                             SnowOpsRepository repository,
                                             AuditService audit,
                                             SnowOpsTime time,
                                             MediaStorageService storage) {
        this.replacements = replacements;
        this.packages = packages;
        this.repository = repository;
        this.audit = audit;
        this.time = time;
        this.storage = storage;
    }

    /** Must run in the import transaction while the recovery package is write-locked. */
    @Transactional
    public StagedReplacement stage(RecoveryPackage recoveryPackage,
                                   MediaStorageService.StagedUpload staged,
                                   RecoveryReplacementKind kind,
                                   String username) {
        String actor = actor(username);
        RecoveryStorageReplacement active = replacements.activeForPackageForUpdate(recoveryPackage.getId()).orElse(null);
        UUID supersededStorageObjectId = null;
        if (active != null) {
            supersededStorageObjectId = active.getReplacementStorageObject().getId();
            active.setStatus(RecoveryReplacementStatus.SUPERSEDED);
            active.setSupersededAt(time.now());
            active.setSupersededBy(actor);
            active.setSupersedeReason("Новая подтверждённая загрузка заменила незавершённую storage-ревизию.");
            audit.workSession(recoveryPackage.getWorkSession(), AuditEventType.RECOVERY_STORAGE_REPLACEMENT_SUPERSEDED,
                actor, "ADMIN", "Незавершённая замена recovery-хранилища " + active.getId()
                    + " заменена новой загрузкой.");
            // Hibernate executes inserts before updates; flush the supersede transition
            // before creating the next row protected by the partial unique index.
            replacements.flush();
        }

        Instant now = time.now();
        MediaStorageObject replacementObject = new MediaStorageObject();
        replacementObject.setStorageKey(staged.key());
        replacementObject.setStorageBackend(storage.currentBackend());
        replacementObject.setStatus(StorageObjectStatus.STAGING);
        replacementObject.setExpectedSha256(staged.sha256());
        replacementObject.setExpectedSizeBytes(staged.sizeBytes());
        replacementObject.setCreatedAt(now);
        replacementObject.setNextAttemptAt(now);
        repository.save(replacementObject);

        RecoveryStorageReplacement replacement = new RecoveryStorageReplacement();
        replacement.setRecoveryPackage(recoveryPackage);
        replacement.setReplacementStorageObject(replacementObject);
        replacement.setPreviousStorageObject(recoveryPackage.getStorageObject());
        replacement.setReplacementKind(kind);
        replacement.setStatus(RecoveryReplacementStatus.PENDING);
        replacement.setBaseContentRevision(recoveryPackage.getContentRevision());
        replacement.setInitiatedBy(actor);
        replacement.setInitiatedAt(now);
        replacements.save(replacement);
        replacements.flush();

        audit.workSession(recoveryPackage.getWorkSession(), AuditEventType.RECOVERY_STORAGE_REPLACEMENT_STAGED,
            actor, "ADMIN", "Подготовлена двухфазная " + kind + "-замена recovery-хранилища "
                + replacement.getId() + "; текущая читаемая ревизия не переключена.");
        return new StagedReplacement(replacement.getId(), replacementObject.getId(), supersededStorageObjectId);
    }

    @Transactional
    public Promotion promote(UUID replacementId) {
        UUID packageId = replacements.packageId(replacementId).orElse(null);
        if (packageId == null) return Promotion.noop();
        // Lock order is always package -> replacement, matching import/stage and retention.
        RecoveryPackage recoveryPackage = packages.requireForUpdate(packageId);
        RecoveryStorageReplacement replacement = replacements.requireForUpdate(replacementId);
        if (replacement.getStatus() != RecoveryReplacementStatus.PENDING
            || !replacement.getRecoveryPackage().getId().equals(recoveryPackage.getId())) {
            return Promotion.noop();
        }
        MediaStorageObject replacementObject = replacement.getReplacementStorageObject();
        if (replacementObject.getStatus() != StorageObjectStatus.READY) {
            return Promotion.noop();
        }
        if (recoveryPackage.getContentRevision() != replacement.getBaseContentRevision()) {
            supersede(replacement, "Базовая ревизия recovery-пакета уже изменилась.", "system");
            return new Promotion(false, null, replacementObject.getId());
        }

        RecoveryReplacementKind kind = replacement.getReplacementKind();
        if (kind == RecoveryReplacementKind.RESTORE && recoveryPackage.getPurgedAt() == null) {
            supersede(replacement, "Recovery-пакет уже содержит активное содержимое.", "system");
            return new Promotion(false, null, replacementObject.getId());
        }
        if (kind == RecoveryReplacementKind.REPAIR && recoveryPackage.getPurgedAt() != null) {
            supersede(replacement, "Recovery-пакет был удалён по retention во время repair.", "system");
            return new Promotion(false, null, replacementObject.getId());
        }

        Instant now = time.now();
        UUID obsoleteObjectId = recoveryPackage.getStorageObject() == null ? null : recoveryPackage.getStorageObject().getId();
        recoveryPackage.setStorageObject(replacementObject);
        recoveryPackage.setStorageKey(replacementObject.getStorageKey());
        recoveryPackage.setStorageBackend(replacementObject.getStorageBackend());
        recoveryPackage.setPayloadCiphertext(null);
        recoveryPackage.setContentRevision(Math.addExact(recoveryPackage.getContentRevision(), 1));
        if (kind == RecoveryReplacementKind.RESTORE) {
            recoveryPackage.setPurgedAt(null);
            recoveryPackage.setPurgedBy(null);
            recoveryPackage.setPurgeReason(null);
            recoveryPackage.setRestoredAt(now);
            recoveryPackage.setRestoredBy(replacement.getInitiatedBy());
        } else {
            recoveryPackage.setStorageRepairCount(Math.addExact(recoveryPackage.getStorageRepairCount(), 1));
            recoveryPackage.setLastStorageRepairAt(now);
            recoveryPackage.setLastStorageRepairBy(replacement.getInitiatedBy());
        }
        // Flush while the replacement row is still PENDING. The DB guard verifies that
        // the READY object and the exact base revision belong to this promotion.
        packages.flush();

        replacement.setStatus(RecoveryReplacementStatus.PROMOTED);
        replacement.setPromotedAt(now);
        replacements.flush();
        audit.workSession(recoveryPackage.getWorkSession(), AuditEventType.RECOVERY_STORAGE_REPLACEMENT_PROMOTED,
            replacement.getInitiatedBy(), "ADMIN", "Двухфазная " + kind + "-замена recovery-хранилища "
                + replacement.getId() + " атомарно переведена на ревизию "
                + recoveryPackage.getContentRevision() + ".");
        if (kind == RecoveryReplacementKind.REPAIR) {
            audit.workSession(recoveryPackage.getWorkSession(), AuditEventType.RECOVERY_STORAGE_REPAIRED,
                replacement.getInitiatedBy(), "ADMIN", "Восстановлена недоступная storage-ревизия recovery-пакета; sha256="
                    + recoveryPackage.getPayloadSha256() + ".");
        }
        return new Promotion(true, obsoleteObjectId, null);
    }

    private void supersede(RecoveryStorageReplacement replacement, String reason, String actor) {
        replacement.setStatus(RecoveryReplacementStatus.SUPERSEDED);
        replacement.setSupersededAt(time.now());
        replacement.setSupersededBy(actor(actor));
        replacement.setSupersedeReason(reason);
        audit.workSession(replacement.getRecoveryPackage().getWorkSession(),
            AuditEventType.RECOVERY_STORAGE_REPLACEMENT_SUPERSEDED, actor(actor), "SYSTEM",
            "Замена recovery-хранилища " + replacement.getId() + " отменена: " + reason);
    }

    private String actor(String value) { return value == null || value.isBlank() ? "system" : value.trim(); }

    public record StagedReplacement(UUID replacementId, UUID storageObjectId, UUID supersededStorageObjectId) {}
    public record Promotion(boolean promoted, UUID obsoleteStorageObjectId, UUID disposableReplacementObjectId) {
        static Promotion noop() { return new Promotion(false, null, null); }
    }
}
