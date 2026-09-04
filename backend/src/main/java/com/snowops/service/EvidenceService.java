package com.snowops.service;

import com.snowops.common.DomainEnums.EvidenceCaptureSource;
import com.snowops.common.DomainEnums.EvidenceMediaType;
import com.snowops.common.DomainEnums.EvidenceStatus;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainEnums.ReportStatus;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.common.DomainEnums.StorageObjectStatus;
import com.snowops.common.GeoSupport;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.RetentionRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.EvidenceMedia;
import com.snowops.model.MediaStorageObject;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.EvidenceMediaView;
import com.snowops.web.ApiModels.EvidenceModerationRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;

@Service
public class EvidenceService {
    private static final Logger log = LoggerFactory.getLogger(EvidenceService.class);
    private static final Map<String, String> EXTENSIONS = Map.of(
        "image/jpeg", "jpg",
        "image/png", "png",
        "image/webp", "webp",
        "video/webm", "webm",
        "video/mp4", "mp4"
    );

    private final SnowOpsRepository repository;
    private final RetentionRepository retentionRepository;
    private final TrackingRepository trackingRepository;
    private final WorkResultRepository resultRepository;
    private final ApiMapper mapper;
    private final MediaStorageService storage;
    private final AuditService auditService;
    private final MediaStorageFinalizer storageFinalizer;
    private final ReportSnapshotService reportSnapshotService;
    private final DriverInputPolicyService driverInputPolicy;
    private final long retentionHours;
    private final long maxFileSizeBytes;
    private final double roadMatchDistanceMeters;
    private final boolean mediaFeatureEnabled;

    public EvidenceService(SnowOpsRepository repository, RetentionRepository retentionRepository,
                           TrackingRepository trackingRepository, WorkResultRepository resultRepository,
                           ApiMapper mapper,
                           MediaStorageService storage,
                           AuditService auditService,
                           MediaStorageFinalizer storageFinalizer,
                           ReportSnapshotService reportSnapshotService,
                           DriverInputPolicyService driverInputPolicy,
                           @Value("${snowops.media.retention-hours}") long retentionHours,
                           @Value("${snowops.media.max-file-size-bytes}") long maxFileSizeBytes,
                           @Value("${snowops.media.road-match-distance-meters}") double roadMatchDistanceMeters,
                           @Value("${snowops.features.media-capture-enabled:false}") boolean mediaFeatureEnabled) {
        this.repository = repository;
        this.retentionRepository = retentionRepository;
        this.trackingRepository = trackingRepository;
        this.resultRepository = resultRepository;
        this.mapper = mapper;
        this.storage = storage;
        this.auditService = auditService;
        this.storageFinalizer = storageFinalizer;
        this.reportSnapshotService = reportSnapshotService;
        this.driverInputPolicy = driverInputPolicy;
        this.retentionHours = retentionHours;
        this.maxFileSizeBytes = maxFileSizeBytes;
        this.roadMatchDistanceMeters = roadMatchDistanceMeters;
        this.mediaFeatureEnabled = mediaFeatureEnabled;
    }

    @Transactional
    public EvidenceMediaView uploadSession(UUID sessionId,
                                           MultipartFile file,
                                           EvidenceMediaType mediaType,
                                           Instant capturedAt,
                                           Double lat,
                                           Double lon,
                                           Double accuracyM,
                                           Integer durationSeconds,
                                           EvidenceCaptureSource captureSource) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        driverInputPolicy.requireInputOpen(session);
        if (!mediaFeatureEnabled) {
            throw DomainException.conflict("MEDIA_CAPTURE_DISABLED", "Фото и видео отключены для этого развёртывания.");
        }
        requireCaptureWindow(session, capturedAt, mediaType, durationSeconds);
        if (file == null || file.isEmpty() || file.getSize() <= 0) {
            throw DomainException.badRequest("EVIDENCE_EMPTY", "Файл фиксации пуст.");
        }
        if (file.getSize() > maxFileSizeBytes) {
            throw DomainException.payloadTooLarge("EVIDENCE_TOO_LARGE", "Файл фиксации превышает допустимый размер.");
        }
        String mimeType = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        String extension = EXTENSIONS.get(mimeType);
        if (extension == null || (mediaType == EvidenceMediaType.PHOTO) != mimeType.startsWith("image/")) {
            throw DomainException.unsupportedMediaType("EVIDENCE_FORMAT_UNSUPPORTED", "Формат фото или видео не поддерживается.");
        }
        if (mediaType == EvidenceMediaType.PHOTO && !session.isMediaCaptureEnabled()) {
            throw DomainException.conflict("PHOTO_CAPTURE_DISABLED", "Фотофиксация отключена для этого выезда.");
        }
        if (mediaType == EvidenceMediaType.VIDEO && !session.isVideoCaptureEnabled()) {
            throw DomainException.conflict("VIDEO_CAPTURE_DISABLED", "Видеофиксация отключена для этого выезда.");
        }
        validateMetadata(mediaType, lat, lon, accuracyM, durationSeconds);

        MediaStorageService.StagedUpload staged;
        try {
            staged = storage.stage(session.getId(), extension, file.getInputStream(), maxFileSizeBytes);
        } catch (java.io.IOException exception) {
            throw new DomainException(org.springframework.http.HttpStatus.BAD_REQUEST, "EVIDENCE_READ_FAILED",
                "Не удалось прочитать файл фиксации.", exception);
        }
        try {
            verifySignature(mimeType, staged.signaturePrefix());
            resultRepository.lockEvidenceDedup(session.getId(), staged.sha256());
            EvidenceMedia existing = resultRepository.evidenceBySha(session.getId(), staged.sha256()).orElse(null);
            if (existing != null) {
                storage.discardStaged(staged.key());
                return mapper.evidence(existing, false);
            }
            long effectiveRetentionHours = session.getSettlement().getEvidenceRetentionHours() > 0
                ? session.getSettlement().getEvidenceRetentionHours() : retentionHours;
            Instant expiresAt = capturedAt.plus(Duration.ofHours(effectiveRetentionHours));
            if (!expiresAt.isAfter(Instant.now())) {
                throw DomainException.gone("EVIDENCE_RETENTION_EXPIRED", "Срок хранения этого файла уже истёк.");
            }

            MediaStorageObject storageObject = new MediaStorageObject();
            storageObject.setStorageKey(staged.key());
            storageObject.setStorageBackend(storage.currentBackend());
            storageObject.setStatus(StorageObjectStatus.STAGING);
            storageObject.setExpectedSha256(staged.sha256());
            storageObject.setExpectedSizeBytes(staged.sizeBytes());
            storageObject.setCreatedAt(Instant.now());
            storageObject.setNextAttemptAt(storageObject.getCreatedAt());
            repository.save(storageObject);

            EvidenceMedia evidence = new EvidenceMedia();
            evidence.setWorkSession(session);
            evidence.setVehicle(session.getVehicle());
            evidence.setMediaType(mediaType);
            evidence.setStatus(EvidenceStatus.PENDING);
            evidence.setCaptureSource(captureSource == null ? EvidenceCaptureSource.PHONE_WEB : captureSource);
            evidence.setCapturedAt(capturedAt);
            if (lat != null) {
                evidence.setPosition(GeoSupport.point(lat, lon));
                var frozenRoad = trackingRepository.closestScopeRoads(
                    session.getId(), lat, lon, roadMatchDistanceMeters).stream().findFirst().orElse(null);
                evidence.setRoadSegment(frozenRoad == null ? null
                    : repository.require(com.snowops.model.RoadSegment.class, frozenRoad.roadId()));
            }
            evidence.setAccuracyM(accuracyM);
            evidence.setDurationSeconds(mediaType == EvidenceMediaType.VIDEO ? durationSeconds : null);
            evidence.setMimeType(mimeType);
            evidence.setSizeBytes(staged.sizeBytes());
            evidence.setSha256(staged.sha256());
            evidence.setPublicVisible(false);
            evidence.setExpiresAt(expiresAt);
            evidence.setStorageKey(staged.key());
            evidence.setStorageObject(storageObject);
            repository.save(evidence);
            repository.flush();
            afterCommit(() -> storageFinalizer.finalizeObject(storageObject.getId()));
            return mapper.evidence(evidence, false);
        } catch (RuntimeException exception) {
            storage.discardStaged(staged.key());
            throw exception;
        }
    }

    private void validateMetadata(EvidenceMediaType mediaType, Double lat, Double lon,
                                  Double accuracyM, Integer durationSeconds) {
        if ((lat == null) != (lon == null)) {
            throw DomainException.badRequest("EVIDENCE_COORDINATES_INCOMPLETE", "Широта и долгота должны передаваться вместе.");
        }
        if (lat != null && (lat < -90 || lat > 90 || lon < -180 || lon > 180)) {
            throw DomainException.badRequest("EVIDENCE_COORDINATES_INVALID", "Координаты файла фиксации находятся вне допустимого диапазона.");
        }
        if (accuracyM != null && accuracyM < 0) {
            throw DomainException.badRequest("EVIDENCE_ACCURACY_INVALID", "Точность GPS не может быть отрицательной.");
        }
        if (mediaType == EvidenceMediaType.VIDEO && (durationSeconds == null
            || durationSeconds < 1 || durationSeconds > 30)) {
            throw DomainException.badRequest("EVIDENCE_DURATION_INVALID", "Для видео укажите длительность от 1 до 30 секунд.");
        }
    }

    @Transactional(readOnly = true)
    public List<EvidenceMediaView> list(UUID sessionId) {
        return list(sessionId, 100);
    }

    @Transactional(readOnly = true)
    public List<EvidenceMediaView> list(UUID sessionId, int limit) {
        repository.require(WorkSession.class, sessionId);
        return resultRepository.evidence(sessionId, limit).stream().map(item -> mapper.evidence(item, false)).toList();
    }

    @Transactional
    public EvidenceMediaView moderate(UUID id, EvidenceModerationRequest request, String username) {
        EvidenceMedia evidence = repository.require(EvidenceMedia.class, id);
        ensureAvailable(evidence);
        if (request.status() == EvidenceStatus.EXPIRED) {
            throw DomainException.badRequest("EVIDENCE_EXPIRATION_MANAGED", "Истечение срока хранения управляется автоматически.");
        }
        EvidenceStatus previousStatus = evidence.getStatus();
        boolean previousPublicVisible = evidence.isPublicVisible();
        boolean requestedPublicVisibility = request.status() == EvidenceStatus.APPROVED && request.publicVisible();
        if (requestedPublicVisibility && hasCurrentPublishedPublicReport(evidence.getWorkSession())
            && currentPublishedEvidence(evidence).isEmpty()) {
            throw DomainException.conflict("EVIDENCE_REPORT_CORRECTION_REQUIRED",
                "Материал не входит в подписанный опубликованный отчёт. Сначала создайте исправляющую версию отчёта.");
        }
        evidence.setStatus(request.status());
        evidence.setPublicVisible(requestedPublicVisibility);
        evidence.setModerationNote(request.moderationNote());
        auditService.workSession(evidence.getWorkSession(),
            com.snowops.common.DomainEnums.AuditEventType.EVIDENCE_MODERATED,
            username, "ADMIN",
            "Модерация evidence " + evidence.getId() + ": " + previousStatus + "/" + previousPublicVisible
                + " → " + evidence.getStatus() + "/" + evidence.isPublicVisible() + ".");
        return mapper.evidence(evidence, false);
    }

    @Transactional(readOnly = true)
    public MediaContent adminContent(UUID id) {
        EvidenceMedia evidence = repository.require(EvidenceMedia.class, id);
        ensureAvailable(evidence);
        return content(evidence, true);
    }

    @Transactional(readOnly = true)
    public MediaContent publicContent(UUID id) {
        EvidenceMedia evidence = repository.require(EvidenceMedia.class, id);
        ensureAvailable(evidence);
        WorkSession session = evidence.getWorkSession();
        Instant cutoff = Instant.now().minus(Duration.ofDays(Math.max(1, session.getSettlement().getReportRetentionDays())));
        var publicReport = resultRepository.report(session.getId(), ReportType.PUBLIC).orElse(null);
        var snapshotEvidence = currentPublishedEvidence(evidence);
        boolean includedInSnapshot = snapshotEvidence
            .map(item -> java.util.Objects.equals(item.sha256(), evidence.getSha256())
                && java.util.Objects.equals(item.mimeType(), evidence.getMimeType())
                && item.sizeBytes() == evidence.getSizeBytes()
                && java.util.Objects.equals(item.mediaType(), evidence.getMediaType())
                && java.util.Objects.equals(item.capturedAt(), evidence.getCapturedAt()))
            .orElse(false);
        if (session.getStatus() != WorkSessionStatus.PUBLISHED
            || evidence.getStatus() != EvidenceStatus.APPROVED || !evidence.isPublicVisible()
            || !session.getSettlement().isPublicEnabled()
            || publicReport == null || publicReport.getStatus() != ReportStatus.PUBLISHED
            || publicReport.getPublishedAt() == null || publicReport.getPublishedAt().isBefore(cutoff)
            || !includedInSnapshot) {
            throw DomainException.notFound("PUBLISHED_EVIDENCE_NOT_FOUND", "Опубликованный материал фиксации не найден.");
        }
        return content(evidence, true);
    }


    private boolean hasCurrentPublishedPublicReport(WorkSession session) {
        return resultRepository.report(session.getId(), ReportType.PUBLIC)
            .filter(report -> report.getStatus() == ReportStatus.PUBLISHED && report.getReportSnapshot() != null)
            .isPresent();
    }

    private Optional<PublishedReportSnapshot.EvidenceSnapshot> currentPublishedEvidence(EvidenceMedia evidence) {
        return resultRepository.report(evidence.getWorkSession().getId(), ReportType.PUBLIC)
            .filter(report -> report.getStatus() == ReportStatus.PUBLISHED && report.getReportSnapshot() != null)
            .flatMap(reportSnapshotService::read)
            .flatMap(snapshot -> {
                // Public media was not signed before schema v6. Never reconstruct
                // evidence membership from mutable rows for a published report.
                if (snapshot.version() < 6 || snapshot.evidence() == null) return Optional.empty();
                return snapshot.evidence().stream().filter(item -> item.id().equals(evidence.getId())).findFirst();
            });
    }

    @Scheduled(fixedDelayString = "${snowops.media.cleanup-delay-ms:3600000}", initialDelayString = "${snowops.media.cleanup-initial-delay-ms:60000}")
    @Transactional
    public void cleanupExpired() {
        Map<com.snowops.model.Settlement, Integer> deletedBySettlement = new HashMap<>();
        for (EvidenceMedia evidence : retentionRepository.claimExpiredEvidence(Instant.now(), 200)) {
            try {
                MediaStorageObject object = evidence.getStorageObject();
                if (object != null) {
                    object.setStatus(StorageObjectStatus.DELETE_PENDING);
                    object.setDeleteRequestedAt(Instant.now());
                    afterCommit(() -> storageFinalizer.deleteObject(object.getId()));
                } else {
                    afterCommit(() -> storage.delete(evidence.getStorageKey()));
                }
                evidence.setStatus(EvidenceStatus.EXPIRED);
                evidence.setPublicVisible(false);
                evidence.setModerationNote("Файл поставлен на удаление по сроку хранения.");
                deletedBySettlement.merge(evidence.getWorkSession().getSettlement(), 1, Integer::sum);
            } catch (RuntimeException exception) {
                log.warn("Could not queue expired evidence {} for deletion", evidence.getId(), exception);
            }
        }
        deletedBySettlement.forEach((settlement, count) -> auditService.settlement(
            settlement, com.snowops.common.DomainEnums.AuditEventType.RETENTION_APPLIED,
            "retention-job", "SYSTEM",
            "Удалено файлов фото/видео по политике хранения: " + count + ". Метаданные об удалении сохранены в журнале."));
    }

    private void requireCaptureWindow(WorkSession session, Instant capturedAt, EvidenceMediaType mediaType,
                                      Integer durationSeconds) {
        if (capturedAt == null || session.getStartedAt() == null
            || (session.getStatus() != WorkSessionStatus.ACTIVE
                && session.getStatus() != WorkSessionStatus.PAUSED
                && session.getStatus() != WorkSessionStatus.COMPLETED)) {
            throw DomainException.conflict("EVIDENCE_UPLOAD_STATUS_INVALID",
                "Буфер фото и видео можно догрузить только до административной проверки выезда.");
        }
        if (capturedAt.isBefore(session.getStartedAt())) {
            throw DomainException.conflict("EVIDENCE_BEFORE_SESSION",
                "Материал снят до фактического начала выезда и не может подтверждать работу.");
        }
        Instant captureEnd = mediaType == EvidenceMediaType.VIDEO && durationSeconds != null
            ? capturedAt.plusSeconds(durationSeconds) : capturedAt;
        Instant upperBound = session.getEndedAt() == null ? Instant.now() : session.getEndedAt();
        if (captureEnd.isAfter(upperBound)) {
            throw DomainException.conflict("EVIDENCE_OUTSIDE_SESSION",
                "Материал снят за пределами фактического рабочего интервала выезда.");
        }
        if (trackingRepository.intervalOverlapsPause(session.getId(), capturedAt, captureEnd)) {
            throw DomainException.conflict("EVIDENCE_DURING_PAUSE",
                "Материал, снятый полностью или частично во время явной паузы, не принимается как подтверждение работы.");
        }
    }

    private void ensureAvailable(EvidenceMedia evidence) {
        if (evidence.getStatus() == EvidenceStatus.EXPIRED || !evidence.getExpiresAt().isAfter(Instant.now())) {
            throw DomainException.gone("EVIDENCE_RETENTION_EXPIRED", "Срок хранения материала фиксации истёк.");
        }
    }

    private MediaContent content(EvidenceMedia evidence, boolean verifyIntegrity) {
        if (evidence.getStorageObject() != null && evidence.getStorageObject().getStatus() != StorageObjectStatus.READY) {
            throw DomainException.conflict("EVIDENCE_STORAGE_NOT_READY", "Файл фиксации ещё обрабатывается хранилищем.");
        }
        String extension = EXTENSIONS.getOrDefault(evidence.getMimeType(), "bin");
        String backend = evidence.getStorageObject() == null ? storage.currentBackend()
            : evidence.getStorageObject().getStorageBackend();
        if (verifyIntegrity) {
            try {
                storage.verifyIntegrity(evidence.getStorageKey(), backend, evidence.getSizeBytes(), evidence.getSha256());
            } catch (DomainException exception) {
                if (exception.code().startsWith("EVIDENCE_INTEGRITY_")) {
                    log.error("Evidence integrity verification failed: evidenceId={}, backend={}, code={}",
                        evidence.getId(), backend, exception.code());
                }
                throw exception;
            }
        }
        return new MediaContent(storage.load(evidence.getStorageKey(), backend), evidence.getMimeType(), evidence.getSizeBytes(),
            evidence.getMediaType().name().toLowerCase() + "-" + evidence.getCapturedAt().toEpochMilli() + "." + extension);
    }

    private void verifySignature(String mimeType, byte[] bytes) {
        boolean valid = switch (mimeType) {
            case "image/jpeg" -> bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
            case "image/png" -> startsWith(bytes, 0x89, 0x50, 0x4e, 0x47);
            case "image/webp" -> bytes.length >= 12 && ascii(bytes, 0, "RIFF") && ascii(bytes, 8, "WEBP");
            case "video/webm" -> startsWith(bytes, 0x1a, 0x45, 0xdf, 0xa3);
            case "video/mp4" -> bytes.length >= 12 && ascii(bytes, 4, "ftyp");
            default -> false;
        };
        if (!valid) {
            throw DomainException.unsupportedMediaType("EVIDENCE_SIGNATURE_MISMATCH", "Содержимое файла не соответствует заявленному типу медиа.");
        }
    }

    private boolean startsWith(byte[] bytes, int... values) {
        if (bytes.length < values.length) return false;
        for (int index = 0; index < values.length; index++) {
            if ((bytes[index] & 0xff) != values[index]) return false;
        }
        return true;
    }

    private boolean ascii(byte[] bytes, int offset, String value) {
        if (bytes.length < offset + value.length()) return false;
        for (int index = 0; index < value.length(); index++) {
            if (bytes[offset + index] != (byte) value.charAt(index)) return false;
        }
        return true;
    }

    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    action.run();
                } catch (RuntimeException exception) {
                    // The database commit has already succeeded. Returning a 5xx here would
                    // make the client retry an upload that is safely queued for reconciliation.
                    log.warn("Post-commit media action failed and will be retried by reconciliation", exception);
                }
            }
        });
    }

    public record MediaContent(Resource resource, String mimeType, long size, String filename) {
    }
}
