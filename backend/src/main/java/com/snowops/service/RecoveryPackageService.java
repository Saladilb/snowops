package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.RecoveryPackageStatus;
import com.snowops.common.DomainEnums.RecoveryReplacementKind;
import com.snowops.common.DomainEnums.StorageObjectStatus;
import com.snowops.common.DomainException;
import com.snowops.common.VersionGuard;
import com.snowops.data.RecoveryPackageRepository;
import com.snowops.data.RecoveryStorageReplacementRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.MediaStorageObject;
import com.snowops.model.RecoveryPackage;
import com.snowops.model.RecoveryStorageReplacement;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import com.snowops.web.OperationalApiModels.RecoveryDecisionRequest;
import com.snowops.web.OperationalApiModels.RecoveryPackageView;
import com.snowops.web.OperationalApiModels.RecoveryRetentionRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RecoveryPackageService {
    private static final Logger log = LoggerFactory.getLogger(RecoveryPackageService.class);
    private final RecoveryPackageRepository packages;
    private final RecoveryStorageReplacementRepository replacementRepository;
    private final SnowOpsRepository repository;
    private final SensitiveDataCipher metadataCipher;
    private final RecoveryPayloadCipher payloadCipher;
    private final RecoveryPackageInspector inspector;
    private final MediaStorageService storage;
    private final MediaStorageFinalizer storageFinalizer;
    private final RecoveryStorageReplacementService replacementService;
    private final RecoveryStorageReplacementCoordinator replacementCoordinator;
    private final AuditService audit;
    private final SnowOpsTime time;
    private final TransactionTemplate transactions;
    private final long maxBytes;
    private final int retentionDays;
    private final int reviewDueDays;
    private final int unresolvedHardExpireDays;

    public RecoveryPackageService(RecoveryPackageRepository packages,
                                  RecoveryStorageReplacementRepository replacementRepository,
                                  SnowOpsRepository repository,
                                  SensitiveDataCipher metadataCipher, RecoveryPayloadCipher payloadCipher,
                                  RecoveryPackageInspector inspector, MediaStorageService storage,
                                  MediaStorageFinalizer storageFinalizer,
                                  RecoveryStorageReplacementService replacementService,
                                  RecoveryStorageReplacementCoordinator replacementCoordinator,
                                  AuditService audit, SnowOpsTime time,
                                  PlatformTransactionManager transactionManager,
                                  @Value("${snowops.recovery.max-package-bytes:209715200}") long maxBytes,
                                  @Value("${snowops.recovery.retention-days:90}") int retentionDays,
                                  @Value("${snowops.recovery.review-due-days:14}") int reviewDueDays,
                                  @Value("${snowops.recovery.unresolved-hard-expire-days:365}") int unresolvedHardExpireDays) {
        this.packages = packages;
        this.replacementRepository = replacementRepository;
        this.repository = repository;
        this.metadataCipher = metadataCipher;
        this.payloadCipher = payloadCipher;
        this.inspector = inspector;
        this.storage = storage;
        this.storageFinalizer = storageFinalizer;
        this.replacementService = replacementService;
        this.replacementCoordinator = replacementCoordinator;
        this.audit = audit;
        this.time = time;
        this.maxBytes = Math.max(1_048_576, maxBytes);
        this.retentionDays = Math.max(1, retentionDays);
        this.reviewDueDays = Math.max(1, reviewDueDays);
        this.unresolvedHardExpireDays = Math.max(this.reviewDueDays, unresolvedHardExpireDays);
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public RecoveryPackageView importPackage(UUID sessionId, MultipartFile file, String username) {
        validateFile(file);
        SessionContext context = transactions.execute(tx -> sessionContext(sessionId));
        if (context == null) throw DomainException.notFound("WORK_SESSION_NOT_FOUND", "Выезд не найден.");
        RecoveryPackageInspector.Inspection inspection = inspector.inspect(file);
        if (!sessionId.equals(inspection.sessionId())) {
            throw DomainException.badRequest("RECOVERY_SESSION_MISMATCH", "Recovery-файл относится к другому выезду.");
        }
        String provenance = verifyProvenance(context, inspection);
        RecoveryPackageView duplicate = transactions.execute(tx -> packages.byDigest(
            context.settlementId(), inspection.payloadSha256()).map(this::view).orElse(null));
        if (duplicate != null && duplicate.contentAvailable()) return duplicate;

        MediaStorageService.StagedUpload staged;
        try (InputStream plaintext = file.getInputStream(); InputStream encrypted = payloadCipher.encrypting(plaintext)) {
            staged = storage.stage(sessionId, "recovery.enc", encrypted, maxBytes + 64);
        } catch (IOException exception) {
            throw DomainException.badRequest("RECOVERY_FILE_INVALID", "Не удалось прочитать recovery-файл.");
        }

        try {
            Created result = transactions.execute(tx -> createRestoreOrDuplicate(
                context, inspection, provenance, staged, actor(username)));
            if (result == null) throw DomainException.internal("RECOVERY_IMPORT_FAILED", "Не удалось сохранить recovery-пакет.");
            if (!result.created()) {
                storage.discardStaged(staged.key());
                return result.view();
            }
            afterCommit(() -> {
                if (result.replacementId() == null) {
                    storageFinalizer.finalizeObject(result.storageObjectId());
                } else {
                    replacementCoordinator.finalizeAndPromote(result.replacementId(), result.storageObjectId(),
                        result.supersededStorageObjectId());
                }
            });
            return result.view();
        } catch (RuntimeException exception) {
            storage.discardStaged(staged.key());
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public List<RecoveryPackageView> list(UUID settlementId, RecoveryPackageStatus status, int limit) {
        List<RecoveryPackage> values = packages.list(settlementId, status, limit);
        Map<UUID, RecoveryStorageReplacement> pending = replacementRepository.activeForPackages(
            values.stream().map(RecoveryPackage::getId).toList());
        return values.stream().map(value -> view(value, pending.get(value.getId()))).toList();
    }

    @Transactional
    public RecoveryContent content(UUID id, String username) {
        RecoveryPackage value = packages.require(id);
        if (value.getPurgedAt() != null) {
            throw DomainException.gone("RECOVERY_CONTENT_PURGED", "Содержимое recovery-пакета удалено по сроку хранения.");
        }
        audit.workSession(value.getWorkSession(), AuditEventType.RECOVERY_PACKAGE_DOWNLOADED,
            actor(username), "ADMIN", "Скачан recovery-пакет " + value.getPayloadSha256() + ".");
        String extension = value.getSchemaVersion() != null
            && (value.getSchemaVersion().contains("v4") || value.getSchemaVersion().contains("v5"))
            ? ".snowops-recovery" : ".json";
        String filename = "snowops-recovery-" + value.getWorkSession().getId() + extension;
        if (value.getPayloadCiphertext() != null) {
            byte[] bytes = metadataCipher.decrypt(value.getPayloadCiphertext());
            return new RecoveryContent(filename, bytes.length, value.getPayloadSha256(),
                () -> new ByteArrayInputStream(bytes));
        }
        if (value.getStorageObject() == null || value.getStorageObject().getStatus() != StorageObjectStatus.READY) {
            throw DomainException.conflict("RECOVERY_CONTENT_NOT_READY",
                "Recovery-пакет ещё переносится в защищённое хранилище. Повторите скачивание позже.");
        }
        String key = value.getStorageKey();
        String backend = value.getStorageBackend();
        long size = value.getPayloadSizeBytes();
        String digest = value.getPayloadSha256();
        return new RecoveryContent(filename, size, digest, () -> {
            Resource resource = storage.load(key, backend);
            return payloadCipher.decrypting(resource.getInputStream());
        });
    }

    @Transactional
    public RecoveryPackageView decide(UUID id, RecoveryDecisionRequest request, String username) {
        if (request.status() == RecoveryPackageStatus.QUARANTINED) {
            throw DomainException.badRequest("RECOVERY_DECISION_INVALID", "Выберите итоговое решение по recovery-пакету.");
        }
        RecoveryPackage value = packages.requireForUpdate(id);
        VersionGuard.require(request.expectedVersion(), value.getVersion(), "recovery-пакет");
        if (value.getStatus() != RecoveryPackageStatus.QUARANTINED) {
            throw DomainException.conflict("RECOVERY_ALREADY_DECIDED", "Решение по recovery-пакету уже принято.");
        }
        WorkSession corrective = request.correctiveSessionId() == null ? null
            : repository.require(WorkSession.class, request.correctiveSessionId());
        validateCorrective(value, corrective);
        value.setStatus(request.status());
        value.setCorrectiveSession(corrective);
        value.setDecisionReason(request.reason().trim());
        value.setDecidedBy(actor(username));
        value.setDecidedAt(time.now());
        repository.flush();
        audit.workSession(value.getWorkSession(), AuditEventType.RECOVERY_PACKAGE_DECIDED,
            actor(username), "ADMIN", "Recovery-пакет " + value.getPayloadSha256()
                + " переведён в статус " + value.getStatus() + ". Решение: " + value.getDecisionReason());
        return view(value);
    }

    @Transactional
    public RecoveryPackageView retention(UUID id, RecoveryRetentionRequest request, String username) {
        RecoveryPackage value = packages.requireForUpdate(id);
        VersionGuard.require(request.expectedVersion(), value.getVersion(), "recovery-пакет");
        if (value.getPurgedAt() != null) {
            throw DomainException.gone("RECOVERY_CONTENT_PURGED", "Содержимое recovery-пакета уже удалено.");
        }
        value.setLegalHold(request.legalHold());
        repository.flush();
        audit.workSession(value.getWorkSession(), AuditEventType.RECOVERY_RETENTION_UPDATED,
            actor(username), "ADMIN", (request.legalHold() ? "Включён" : "Снят")
                + " legal hold recovery-пакета. Причина: " + request.reason().trim());
        return view(value);
    }

    private SessionContext sessionContext(UUID sessionId) {
        WorkSession session = repository.require(WorkSession.class, sessionId);
        return new SessionContext(session.getId(), session.getSettlement().getId(),
            session.getRecoverySigningSecretCiphertext());
    }

    private Created createRestoreOrDuplicate(SessionContext context, RecoveryPackageInspector.Inspection inspection,
                                             String provenance, MediaStorageService.StagedUpload staged, String username) {
        Settlement settlement = repository.requireSettlementForUpdate(context.settlementId());
        RecoveryPackage existing = packages.byDigestForUpdate(context.settlementId(), inspection.payloadSha256()).orElse(null);
        if (existing != null) {
            requireSameRecoverySource(existing, context, inspection, provenance);
            if (contentAvailable(existing)) return new Created(false, null, null, null, view(existing));
            RecoveryReplacementKind kind = existing.getPurgedAt() == null
                ? RecoveryReplacementKind.REPAIR : RecoveryReplacementKind.RESTORE;
            RecoveryStorageReplacementService.StagedReplacement replacement =
                replacementService.stage(existing, staged, kind, username);
            return new Created(true, replacement.storageObjectId(), replacement.replacementId(),
                replacement.supersededStorageObjectId(), view(existing,
                    replacementRepository.activeForPackage(existing.getId()).orElse(null)));
        }
        WorkSession session = repository.requireWorkSessionForUpdate(context.sessionId());
        if (!session.getSettlement().getId().equals(context.settlementId())) {
            throw DomainException.conflict("RECOVERY_SESSION_CHANGED", "Принадлежность выезда была изменена.");
        }
        Instant now = time.now();
        MediaStorageObject storageObject = new MediaStorageObject();
        storageObject.setStorageKey(staged.key());
        storageObject.setStorageBackend(storage.currentBackend());
        storageObject.setStatus(StorageObjectStatus.STAGING);
        storageObject.setExpectedSha256(staged.sha256());
        storageObject.setExpectedSizeBytes(staged.sizeBytes());
        storageObject.setCreatedAt(now);
        storageObject.setNextAttemptAt(now);
        repository.save(storageObject);

        RecoveryPackage value = new RecoveryPackage();
        value.setSettlement(settlement);
        value.setWorkSession(session);
        value.setSchemaVersion(inspection.envelopeSchema());
        value.setPayloadSha256(inspection.payloadSha256());
        value.setPayloadHmacSha256(inspection.payloadHmacSha256());
        value.setProvenance(provenance);
        value.setStorageObject(storageObject);
        value.setStorageKey(staged.key());
        value.setStorageBackend(storage.currentBackend());
        value.setPayloadSizeBytes(inspection.fileSizeBytes());
        value.setGpsPointsCount(inspection.gpsPointsCount());
        value.setMediaItemsCount(inspection.mediaItemsCount());
        value.setLifecycleCommandPresent(inspection.lifecycleCommandPresent());
        value.setExportedAt(inspection.exportedAt());
        value.setImportedBy(username);
        value.setContentExpiresAt(now.plus(Duration.ofDays(retentionDays)));
        value.setReviewDueAt(now.plus(Duration.ofDays(reviewDueDays)));
        value.setHardExpireAt(now.plus(Duration.ofDays(unresolvedHardExpireDays)));
        packages.save(value);
        repository.flush();
        audit.workSession(session, AuditEventType.RECOVERY_PACKAGE_IMPORTED, username, "ADMIN",
            "Recovery-пакет помещён в карантин: GPS=" + value.getGpsPointsCount()
                + ", media=" + value.getMediaItemsCount() + ", provenance=" + provenance
                + ", sha256=" + value.getPayloadSha256() + ".");
        return new Created(true, storageObject.getId(), null, null, view(value));
    }


    private void requireSameRecoverySource(RecoveryPackage existing, SessionContext context,
                                           RecoveryPackageInspector.Inspection inspection, String provenance) {
        boolean same = existing.getWorkSession().getId().equals(context.sessionId())
            && existing.getSchemaVersion().equals(inspection.envelopeSchema())
            && existing.getPayloadSizeBytes() == inspection.fileSizeBytes()
            && existing.getGpsPointsCount() == inspection.gpsPointsCount()
            && existing.getMediaItemsCount() == inspection.mediaItemsCount()
            && existing.isLifecycleCommandPresent() == inspection.lifecycleCommandPresent()
            && java.util.Objects.equals(existing.getExportedAt(), inspection.exportedAt())
            && java.util.Objects.equals(existing.getPayloadHmacSha256(), inspection.payloadHmacSha256())
            && java.util.Objects.equals(existing.getProvenance(), provenance);
        if (!same) {
            throw DomainException.conflict("RECOVERY_REIMPORT_SOURCE_MISMATCH",
                "Повторная загрузка не совпадает с исходными метаданными удалённого recovery-пакета.");
        }
    }

    private boolean contentAvailable(RecoveryPackage value) {
        return value.getPurgedAt() == null && (value.getPayloadCiphertext() != null
            || value.getStorageObject() != null && value.getStorageObject().getStatus() == StorageObjectStatus.READY);
    }

    private String verifyProvenance(SessionContext context, RecoveryPackageInspector.Inspection inspection) {
        if (!inspection.signedFormat()) return "UNVERIFIED_IMPORT";
        if (inspection.payloadHmacSha256() == null || !inspection.payloadHmacSha256().matches("[0-9a-f]{64}")) {
            throw DomainException.badRequest("RECOVERY_SIGNATURE_REQUIRED",
                "Подписанный recovery-пакет не содержит корректную HMAC-подпись.");
        }
        if (context.signingSecretCiphertext() == null) {
            throw DomainException.badRequest("RECOVERY_SIGNATURE_UNAVAILABLE",
                "Для этого старого выезда сервер не выдавал ключ подписи recovery-пакета.");
        }
        String secret = metadataCipher.decryptString(context.signingSecretCiphertext());
        String expected = hmac(inspection.payloadSha256(), secret);
        if (!MessageDigest.isEqual(HexFormat.of().parseHex(expected),
            HexFormat.of().parseHex(inspection.payloadHmacSha256()))) {
            throw DomainException.badRequest("RECOVERY_SIGNATURE_MISMATCH",
                "Recovery-пакет не подписан ключом этого водительского выезда.");
        }
        return "DRIVER_SESSION_SIGNED";
    }

    private String hmac(String digest, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(digest.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception exception) {
            throw DomainException.internal("RECOVERY_SIGNATURE_FAILED",
                "Не удалось проверить подпись recovery-пакета.", exception);
        }
    }

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw DomainException.badRequest("RECOVERY_FILE_REQUIRED", "Выберите recovery-файл.");
        }
        if (file.getSize() <= 0 || file.getSize() > maxBytes) {
            throw DomainException.payloadTooLarge("RECOVERY_FILE_TOO_LARGE",
                "Recovery-файл превышает допустимый размер " + maxBytes + " байт.");
        }
    }

    private void validateCorrective(RecoveryPackage value, WorkSession corrective) {
        if (corrective != null && (!corrective.getSettlement().getId().equals(value.getSettlement().getId())
            || corrective.getOperation() == null || value.getWorkSession().getOperation() == null
            || !corrective.getOperation().getId().equals(value.getWorkSession().getOperation().getId())
            || corrective.getCorrectiveParentSession() == null
            || !corrective.getCorrectiveParentSession().getId().equals(value.getWorkSession().getId()))) {
            throw DomainException.badRequest("RECOVERY_CORRECTIVE_SESSION_MISMATCH",
                "Укажите корректирующий выезд, который напрямую исправляет исходный выезд recovery-пакета.");
        }
    }

    private RecoveryPackageView view(RecoveryPackage value) {
        return view(value, replacementRepository.activeForPackage(value.getId()).orElse(null));
    }

    private RecoveryPackageView view(RecoveryPackage value, RecoveryStorageReplacement pendingReplacement) {
        boolean available = contentAvailable(value);
        return new RecoveryPackageView(value.getId(), value.getSettlement().getId(), value.getWorkSession().getId(),
            value.getCorrectiveSession() == null ? null : value.getCorrectiveSession().getId(),
            value.getSchemaVersion(), value.getPayloadSha256(), value.getPayloadHmacSha256(), value.getProvenance(),
            value.getPayloadSizeBytes(), available, pendingReplacement != null,
            pendingReplacement == null ? null : pendingReplacement.getReplacementKind(),
            pendingReplacement == null ? null : pendingReplacement.getInitiatedAt(),
            pendingReplacement == null ? null : pendingReplacement.getInitiatedBy(),
            value.getContentExpiresAt(), value.getReviewDueAt(), value.getHardExpireAt(),
            value.getStatus() == RecoveryPackageStatus.QUARANTINED && value.getReviewDueAt() != null && value.getReviewDueAt().isBefore(time.now()),
            value.isLegalHold(), value.getPurgedAt(), value.getContentRevision(), value.getRestoredAt(), value.getRestoredBy(),
            value.getStorageRepairCount(), value.getLastStorageRepairAt(), value.getLastStorageRepairBy(),
            value.getGpsPointsCount(), value.getMediaItemsCount(), value.isLifecycleCommandPresent(),
            value.getExportedAt(), value.getStatus(), value.getImportedBy(), value.getCreatedAt(), value.getDecidedBy(),
            value.getDecidedAt(), value.getDecisionReason(), value.getVersion());
    }

    private void afterCommit(Runnable action) {
        Runnable guarded = () -> {
            try { action.run(); }
            catch (RuntimeException exception) {
                log.warn("Recovery storage finalization was deferred to reconciliation", exception);
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            guarded.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { guarded.run(); }
        });
    }

    private String actor(String value) { return value == null || value.isBlank() ? "system" : value.trim(); }

    private record SessionContext(UUID sessionId, UUID settlementId, String signingSecretCiphertext) {}
    private record Created(boolean created, UUID storageObjectId, UUID replacementId, UUID supersededStorageObjectId, RecoveryPackageView view) {}

    @FunctionalInterface
    public interface InputStreamOpener { InputStream open() throws IOException; }
    public record RecoveryContent(String filename, long size, String sha256, InputStreamOpener opener) {}
}
