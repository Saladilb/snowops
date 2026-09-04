package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.NotificationEventCategory;
import com.snowops.common.DomainEnums.PublicVisibilityProfile;
import com.snowops.common.DomainEnums.ResidentIssueIntakeMode;
import com.snowops.common.DomainEnums.ResidentIssueStatus;
import com.snowops.common.DomainEnums.ResidentIssueType;
import com.snowops.common.DomainEnums.StorageObjectStatus;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.common.VersionGuard;
import com.snowops.data.ResidentIssueRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.MediaStorageObject;
import com.snowops.model.ResidentIssue;
import com.snowops.model.RoadSegment;
import com.snowops.model.Settlement;
import com.snowops.web.ResidentIssueApiModels.ResidentIssuePublicationReviewRequest;
import com.snowops.web.ResidentIssueApiModels.ResidentIssueSummary;
import com.snowops.web.ResidentIssueApiModels.ResidentIssueUpdateRequest;
import com.snowops.web.ResidentIssueApiModels.ResidentIssueView;
import com.snowops.web.ResidentIssueApiModels.ResidentRepeatRunPreview;
import com.snowops.web.ResidentIssueApiModels.ResidentRepeatRunRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class ResidentIssueService {
    private static final Map<String, String> PHOTO_EXTENSIONS = Map.of(
        "image/jpeg", "jpg", "image/png", "png", "image/webp", "webp");
    private static final List<ResidentIssueStatus> OPEN = List.of(
        ResidentIssueStatus.NEW, ResidentIssueStatus.CONFIRMED,
        ResidentIssueStatus.PLANNED, ResidentIssueStatus.IN_PROGRESS);

    private final SnowOpsRepository repository;
    private final ResidentIssueRepository issues;
    private final ResidentRepeatRunService repeatRuns;
    private final MediaStorageService storage;
    private final MediaStorageFinalizer storageFinalizer;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SecureRandom random = new SecureRandom();
    private final long maxPhotoBytes;

    public ResidentIssueService(SnowOpsRepository repository,
                                ResidentIssueRepository issues,
                                ResidentRepeatRunService repeatRuns,
                                MediaStorageService storage,
                                MediaStorageFinalizer storageFinalizer,
                                AuditService audit,
                                NotificationService notifications,
                                @Value("${snowops.resident-issues.max-photo-bytes:5242880}") long maxPhotoBytes) {
        this.repository = repository;
        this.issues = issues;
        this.repeatRuns = repeatRuns;
        this.storage = storage;
        this.storageFinalizer = storageFinalizer;
        this.audit = audit;
        this.notifications = notifications;
        this.maxPhotoBytes = Math.max(1024, maxPhotoBytes);
    }

    @Transactional
    public ResidentIssueView createPublic(String slug, UUID roadId, ResidentIssueType type,
                                          String description, MultipartFile photo) {
        Settlement settlement = repository.settlementBySlug(normalize(slug))
            .filter(Settlement::isPublicEnabled)
            .orElseThrow(() -> DomainException.notFound(
                "PUBLIC_SETTLEMENT_NOT_FOUND", "Публичная территория не найдена."));
        requireIntakeOpen(settlement);
        if (photo != null && !photo.isEmpty() && !settlement.isResidentIssuePhotoEnabled()) {
            throw DomainException.conflict("RESIDENT_ISSUE_PHOTO_DISABLED",
                "Эта территория принимает обращения без фотографий.");
        }
        if (roadId == null || type == null) {
            throw DomainException.badRequest(
                "RESIDENT_ISSUE_FIELDS_REQUIRED", "Выберите дорогу и тип проблемы.");
        }
        String normalizedDescription = description == null ? "" : description.trim();
        if (normalizedDescription.length() < 5 || normalizedDescription.length() > 1200) {
            throw DomainException.badRequest(
                "RESIDENT_ISSUE_DESCRIPTION_INVALID", "Описание должно содержать от 5 до 1200 символов.");
        }
        RoadSegment road = repository.require(RoadSegment.class, roadId);
        if (!road.getSettlement().getId().equals(settlement.getId()) || !road.isWinterActive()) {
            throw DomainException.badRequest(
                "RESIDENT_ISSUE_ROAD_INVALID", "Выбранная дорога не относится к публичному зимнему контуру.");
        }

        settlement = repository.requireSettlementForUpdate(settlement.getId());
        requireIntakeOpen(settlement);
        ResidentIssue duplicate = issues.duplicateForUpdate(
            settlement.getId(), roadId, type, Instant.now().minus(Duration.ofHours(24))).orElse(null);
        if (duplicate != null) {
            duplicate.setSupportCount(duplicate.getSupportCount() + 1);
            notifications.queue(settlement, "RESIDENT_ISSUE_SUPPORTED", NotificationEventCategory.INCIDENTS,
                "Обращение " + duplicate.getPublicCode() + " дополнительно подтвердил ещё один житель. "
                    + "Всего подтверждений: " + duplicate.getSupportCount() + ".");
            return view(duplicate, true);
        }

        ResidentIssue issue = new ResidentIssue();
        issue.setSettlement(settlement);
        issue.setRoadSegment(road);
        issue.setLinkedWorkSession(issues.latestRelevantSession(
            settlement.getId(), roadId, Instant.now().minus(Duration.ofDays(120))).orElse(null));
        issue.setPublicCode(newUniquePublicCode());
        issue.setType(type);
        issue.setStatus(ResidentIssueStatus.NEW);
        issue.setDescription(normalizedDescription);
        issue.setPublicDescription(null);
        issue.setPublicPhotoVisible(false);
        repository.save(issue);
        repository.flush();
        if (photo != null && !photo.isEmpty()) attachPhoto(issue, photo);
        audit.settlement(settlement, AuditEventType.RESIDENT_ISSUE_CREATED, "resident", "PUBLIC",
            "Создано обращение " + issue.getPublicCode() + " по дороге " + road.getName() + ".");
        notifications.queue(settlement, "RESIDENT_ISSUE_CREATED", NotificationEventCategory.INCIDENTS,
            "Новое обращение жителей " + issue.getPublicCode() + ": " + road.getName()
                + ". Текст доступен управляющему и требует модерации.");
        return view(issue, true);
    }

    @Transactional(readOnly = true)
    public List<ResidentIssueView> listAdmin(UUID settlementId, int limit) {
        repository.require(Settlement.class, settlementId);
        return issues.list(settlementId, Math.max(1, Math.min(limit, 500))).stream()
            .map(issue -> view(issue, false)).toList();
    }

    @Transactional(readOnly = true)
    public List<ResidentIssueView> publicOpen(UUID settlementId, int limit) {
        Settlement settlement = repository.require(Settlement.class, settlementId);
        if (!settlement.isPublicEnabled()) return List.of();
        return issues.publicOpen(settlementId, Math.max(1, Math.min(limit, 50))).stream()
            .filter(issue -> OPEN.contains(issue.getStatus()))
            .map(issue -> view(issue, true)).toList();
    }

    @Transactional(readOnly = true)
    public ResidentIssueView publicStatus(String slug, String code) {
        Settlement settlement = repository.settlementBySlug(normalize(slug))
            .filter(Settlement::isPublicEnabled)
            .orElseThrow(() -> DomainException.notFound(
                "PUBLIC_SETTLEMENT_NOT_FOUND", "Публичная территория не найдена."));
        ResidentIssue issue = issues.byPublicCode(normalizeCode(code))
            .filter(value -> value.getSettlement().getId().equals(settlement.getId()))
            .orElseThrow(() -> DomainException.notFound(
                "RESIDENT_ISSUE_NOT_FOUND", "Обращение не найдено."));
        return view(issue, true);
    }

    @Transactional(readOnly = true)
    public boolean intakeOpen(Settlement settlement) {
        if (settlement == null || !settlement.isPublicEnabled()) return false;
        return switch (settlement.getResidentIssueIntakeMode()) {
            case DISABLED -> false;
            case ALWAYS -> true;
            case PUBLISHED_ONLY -> issues.publishedSessionExists(settlement.getId());
        };
    }

    @Transactional(readOnly = true)
    public String intakeMessage(Settlement settlement) {
        if (settlement == null || !settlement.isPublicEnabled()) {
            return "Публичная страница территории отключена.";
        }
        return switch (settlement.getResidentIssueIntakeMode()) {
            case DISABLED -> "Управляющий отключил приём обращений через SnowOps.";
            case ALWAYS -> "Можно сообщить о зимней проблеме на выбранной улице.";
            case PUBLISHED_ONLY -> issues.publishedSessionExists(settlement.getId())
                ? "Можно сообщить о проблеме после опубликованной уборки."
                : "Обращения откроются после публикации первого проверенного результата уборки.";
        };
    }

    @Transactional(readOnly = true)
    public UUID settlementId(UUID id) {
        return repository.require(ResidentIssue.class, id).getSettlement().getId();
    }

    @Transactional(readOnly = true)
    public UUID settlementIdByCode(String code) {
        return issues.byPublicCode(normalizeCode(code))
            .map(value -> value.getSettlement().getId())
            .orElseThrow(() -> DomainException.notFound(
                "RESIDENT_ISSUE_NOT_FOUND", "Обращение не найдено."));
    }

    @Transactional
    public ResidentIssueView update(UUID id, ResidentIssueUpdateRequest request, String username) {
        ResidentIssue issue = issues.requireForUpdate(id);
        if (request.expectedVersion() != null) {
            VersionGuard.require(request.expectedVersion(), issue.getVersion(), "обращение жителя");
        }
        ResidentIssueStatus target = request.status();
        if (issue.getStatus() == ResidentIssueStatus.RESOLVED
            || issue.getStatus() == ResidentIssueStatus.REJECTED) {
            throw DomainException.conflict(
                "RESIDENT_ISSUE_ALREADY_CLOSED",
                "Закрытое обращение нельзя изменить без отдельной процедуры повторного открытия.");
        }
        if (target == ResidentIssueStatus.DUPLICATE) {
            throw DomainException.badRequest(
                "RESIDENT_ISSUE_DUPLICATE_MANAGED_AUTOMATICALLY",
                "Одинаковые публичные обращения объединяются автоматически.");
        }
        if (target == ResidentIssueStatus.NEW || target == ResidentIssueStatus.PLANNED
            || target == ResidentIssueStatus.IN_PROGRESS) {
            throw DomainException.conflict(
                "RESIDENT_ISSUE_STATUS_MANAGED_BY_WORKFLOW",
                "Этот статус изменяется автоматически.");
        }
        if (target == ResidentIssueStatus.CONFIRMED
            && issue.getStatus() != ResidentIssueStatus.NEW
            && issue.getStatus() != ResidentIssueStatus.CONFIRMED) {
            throw DomainException.conflict(
                "RESIDENT_ISSUE_CONFIRMATION_INVALID",
                "Подтвердить можно только новое или уже подтверждённое обращение.");
        }
        if (issue.getStatus() == ResidentIssueStatus.NEW
            && target != ResidentIssueStatus.CONFIRMED
            && target != ResidentIssueStatus.REJECTED) {
            throw DomainException.conflict(
                "RESIDENT_ISSUE_MODERATION_REQUIRED",
                "Сначала подтвердите обращение и подготовьте обезличенный публичный текст либо отклоните его.");
        }

        String resolution = blankToNull(request.resolutionComment());
        String publicResolution = blankToNull(request.publicResolutionComment());
        if (target == ResidentIssueStatus.RESOLVED || target == ResidentIssueStatus.REJECTED) {
            if (resolution == null || resolution.length() < 3) {
                throw DomainException.badRequest(
                    "RESIDENT_ISSUE_RESOLUTION_REQUIRED",
                    "Укажите внутренний комментарий: что было сделано либо почему проблема не подтвердилась.");
            }
            if (publicResolution == null || publicResolution.length() < 3) {
                throw DomainException.badRequest(
                    "RESIDENT_ISSUE_PUBLIC_RESOLUTION_REQUIRED",
                    "Подготовьте отдельный обезличенный ответ жителю минимум из трёх символов.");
            }
        }
        if (target == ResidentIssueStatus.CONFIRMED) {
            String publicDescription = blankToNull(request.publicDescription());
            if (publicDescription == null || publicDescription.length() < 3) {
                throw DomainException.badRequest(
                    "RESIDENT_ISSUE_PUBLIC_TEXT_REQUIRED",
                    "Подготовьте обезличенный публичный текст минимум из трёх символов.");
            }
            issue.setPublicDescription(publicDescription);
            boolean publishPhoto = Boolean.TRUE.equals(request.publishPhoto());
            if (publishPhoto && issue.getPhotoStorageObject() == null) {
                throw DomainException.badRequest(
                    "RESIDENT_ISSUE_PUBLIC_PHOTO_MISSING", "У обращения нет фотографии для публикации.");
            }
            if (publishPhoto && !issue.getSettlement().isResidentIssuePhotoEnabled()) {
                throw DomainException.conflict(
                    "RESIDENT_ISSUE_PHOTO_DISABLED", "Публикация фотографий обращений отключена в настройках территории.");
            }
            issue.setPublicPhotoVisible(publishPhoto);
            issue.setPublicationReviewRequired(false);
            issue.setStatus(ResidentIssueStatus.CONFIRMED);
            issue.setResolutionComment(null);
            issue.setPublicResolutionComment(null);
            issue.setResolvedAt(null);
        } else {
            issue.setStatus(target);
            issue.setResolutionComment(resolution);
            issue.setPublicResolutionComment(publicResolution);
            issue.setResolvedAt(target == ResidentIssueStatus.RESOLVED ? Instant.now() : null);
            issue.setPublicationReviewRequired(false);
            if (target == ResidentIssueStatus.REJECTED) {
                issue.setPublicPhotoVisible(false);
            }
        }

        audit.settlement(issue.getSettlement(), AuditEventType.RESIDENT_ISSUE_UPDATED,
            actor(username), "ADMIN",
            "Обращение " + issue.getPublicCode() + " переведено в статус " + target + ".");
        if (target == ResidentIssueStatus.RESOLVED || target == ResidentIssueStatus.REJECTED) {
            notifications.queue(issue.getSettlement(), "RESIDENT_ISSUE_UPDATED",
                NotificationEventCategory.INCIDENTS,
                "Обращение " + issue.getPublicCode() + ": " + target + ". "
                    + (issue.getPublicResolutionComment() == null ? "" : issue.getPublicResolutionComment()));
        }
        return view(issue, false);
    }

    public ResidentRepeatRunPreview previewRepeatRun(UUID id, ResidentRepeatRunRequest request) {
        return repeatRuns.preview(id, request);
    }

    public ResidentIssueView createRepeatRun(UUID id, ResidentRepeatRunRequest request, String username) {
        return repeatRuns.create(id, request, username, issue -> view(issue, false));
    }

    @Transactional
    public ResidentIssueView reviewPublication(UUID id, ResidentIssuePublicationReviewRequest request,
                                               String username) {
        ResidentIssue issue = issues.requireForUpdate(id);
        VersionGuard.require(request.expectedVersion(), issue.getVersion(), "публичную версию обращения");
        if (issue.getStatus() == ResidentIssueStatus.NEW || issue.getStatus() == ResidentIssueStatus.DUPLICATE) {
            throw DomainException.conflict("RESIDENT_ISSUE_PUBLICATION_REVIEW_INVALID",
                "Публичную версию можно проверять только после первичной модерации обращения.");
        }
        String publicDescription = blankToNull(request.publicDescription());
        String publicResolution = blankToNull(request.publicResolutionComment());
        if (issue.getStatus() != ResidentIssueStatus.REJECTED
            && (publicDescription == null || publicDescription.length() < 3)) {
            throw DomainException.badRequest("RESIDENT_ISSUE_PUBLIC_TEXT_REQUIRED",
                "Подготовьте обезличенный публичный текст минимум из трёх символов.");
        }
        if ((issue.getStatus() == ResidentIssueStatus.RESOLVED
            || issue.getStatus() == ResidentIssueStatus.REJECTED)
            && (publicResolution == null || publicResolution.length() < 3)) {
            throw DomainException.badRequest("RESIDENT_ISSUE_PUBLIC_RESOLUTION_REQUIRED",
                "Подготовьте отдельный обезличенный публичный ответ минимум из трёх символов.");
        }
        boolean publishPhoto = Boolean.TRUE.equals(request.publishPhoto());
        if (publishPhoto && issue.getPhotoStorageObject() == null) {
            throw DomainException.badRequest("RESIDENT_ISSUE_PUBLIC_PHOTO_MISSING",
                "У обращения нет фотографии для публикации.");
        }
        if (publishPhoto && !issue.getSettlement().isResidentIssuePhotoEnabled()) {
            throw DomainException.conflict("RESIDENT_ISSUE_PHOTO_DISABLED",
                "Публикация фотографий обращений отключена в настройках территории.");
        }
        issue.setPublicDescription(issue.getStatus() == ResidentIssueStatus.REJECTED ? null : publicDescription);
        if (issue.getStatus() == ResidentIssueStatus.RESOLVED
            || issue.getStatus() == ResidentIssueStatus.REJECTED
            || publicResolution != null) {
            issue.setPublicResolutionComment(publicResolution);
        }
        issue.setPublicPhotoVisible(publishPhoto && issue.getStatus() != ResidentIssueStatus.REJECTED);
        issue.setPublicationReviewRequired(false);
        audit.settlement(issue.getSettlement(), AuditEventType.RESIDENT_ISSUE_UPDATED,
            actor(username), "ADMIN",
            "Повторно проверена публичная версия обращения " + issue.getPublicCode() + ".");
        return view(issue, false);
    }

    @Transactional(readOnly = true)
    public PhotoContent photo(String code, boolean publicAccess) {
        ResidentIssue issue = issues.byPublicCode(normalizeCode(code))
            .orElseThrow(() -> DomainException.notFound(
                "RESIDENT_ISSUE_NOT_FOUND", "Обращение не найдено."));
        if (publicAccess && (!issue.getSettlement().isPublicEnabled()
            || issue.getStatus() == ResidentIssueStatus.NEW
            || issue.getStatus() == ResidentIssueStatus.REJECTED
            || !issue.isPublicPhotoVisible()
            || !issue.getSettlement().isResidentIssuePhotoEnabled()
            || !publicEvidenceVisible(issue.getSettlement()))) {
            throw DomainException.notFound(
                "RESIDENT_ISSUE_PHOTO_NOT_FOUND", "Фотография обращения недоступна.");
        }
        MediaStorageObject object = issue.getPhotoStorageObject();
        if (object == null || object.getStatus() != StorageObjectStatus.READY) {
            throw DomainException.notFound(
                "RESIDENT_ISSUE_PHOTO_NOT_FOUND", "Фотография обращения ещё не готова или отсутствует.");
        }
        return new PhotoContent(
            storage.load(object.getStorageKey(), object.getStorageBackend()),
            issue.getPhotoMimeType(), issue.getPhotoSizeBytes(), issue.getPublicCode());
    }

    public ResidentIssueSummary summary(List<ResidentIssueView> values) {
        int open = (int) values.stream().filter(item -> OPEN.contains(item.status())).count();
        return new ResidentIssueSummary(
            open, count(values, ResidentIssueStatus.NEW),
            count(values, ResidentIssueStatus.PLANNED),
            count(values, ResidentIssueStatus.IN_PROGRESS),
            count(values, ResidentIssueStatus.RESOLVED));
    }

    private void requireIntakeOpen(Settlement settlement) {
        if (!intakeOpen(settlement)) {
            throw DomainException.conflict(
                "RESIDENT_ISSUE_INTAKE_CLOSED", intakeMessage(settlement));
        }
    }


    private ResidentIssueView view(ResidentIssue issue, boolean publicView) {
        boolean exposePhoto = issue.getPhotoStorageObject() != null
            && (!publicView || (issue.isPublicPhotoVisible()
                && issue.getSettlement().isResidentIssuePhotoEnabled()
                && publicEvidenceVisible(issue.getSettlement())
                && issue.getStatus() != ResidentIssueStatus.NEW
                && issue.getStatus() != ResidentIssueStatus.REJECTED));
        String photoUrl = !exposePhoto ? null
            : publicView ? "/public/issues/" + issue.getPublicCode() + "/photo"
            : "/api/resident-issues/" + issue.getPublicCode() + "/photo";
        String description = publicView ? publicDescription(issue) : issue.getDescription();
        return new ResidentIssueView(
            issue.getId(), issue.getPublicCode(), issue.getSettlement().getId(),
            issue.getRoadSegment() == null ? null : issue.getRoadSegment().getId(),
            issue.getRoadSegment() == null ? "Участок не указан" : issue.getRoadSegment().getName(),
            issue.getLinkedWorkSession() == null ? null : issue.getLinkedWorkSession().getId(),
            issue.getLinkedWorkSession() == null || issue.getLinkedWorkSession().getVehicle() == null
                ? null : issue.getLinkedWorkSession().getVehicle().getId(),
            issue.getLinkedWorkSession() == null || issue.getLinkedWorkSession().getContractor() == null
                ? null : issue.getLinkedWorkSession().getContractor().getId(),
            issue.getLinkedWorkSession() == null || issue.getLinkedWorkSession().getWeatherEvent() == null
                ? null : issue.getLinkedWorkSession().getWeatherEvent().getId(),
            issue.getLinkedWorkSession() == null ? null : issue.getLinkedWorkSession().getSessionMode(),
            issue.getLinkedWorkSession() == null ? null : issue.getLinkedWorkSession().getDriverName(),
            issue.getLinkedWorkSession() == null ? null
                : MoneySupport.kopecksToRubles(
                    issue.getLinkedWorkSession().getHourlyRateKopecks()).longValue(),
            issue.getRepeatSession() == null ? null : issue.getRepeatSession().getId(),
            issue.getType(), issue.getStatus(), description,
            publicView ? null : issue.getPublicDescription(),
            publicView ? null : issue.getResolutionComment(),
            publicResolution(issue), issue.getSupportCount(), photoUrl,
            issue.isPublicPhotoVisible(), publicView ? false : issue.isPublicationReviewRequired(),
            issue.getCreatedAt(), issue.getUpdatedAt(),
            issue.getResolvedAt(), issue.getVersion());
    }

    private String publicDescription(ResidentIssue issue) {
        if (issue.getStatus() == ResidentIssueStatus.NEW) {
            return "Текст обращения проходит проверку управляющим.";
        }
        if (issue.getStatus() == ResidentIssueStatus.REJECTED) {
            return "Обращение проверено и не подтверждено.";
        }
        return safePublicText(issue);
    }

    private String safePublicText(ResidentIssue issue) {
        return issue.getPublicDescription() == null || issue.getPublicDescription().isBlank()
            ? "Подтверждённая зимняя проблема на выбранной улице."
            : issue.getPublicDescription();
    }

    private String publicResolution(ResidentIssue issue) {
        if (issue.getPublicResolutionComment() != null && !issue.getPublicResolutionComment().isBlank()) {
            return issue.getPublicResolutionComment();
        }
        if (issue.getStatus() == ResidentIssueStatus.RESOLVED) return "Обращение закрыто управляющим.";
        if (issue.getStatus() == ResidentIssueStatus.REJECTED) return "Обращение проверено и не подтверждено.";
        return null;
    }

    private void attachPhoto(ResidentIssue issue, MultipartFile photo) {
        if (photo.getSize() <= 0 || photo.getSize() > maxPhotoBytes) {
            throw DomainException.payloadTooLarge(
                "RESIDENT_ISSUE_PHOTO_TOO_LARGE",
                "Фотография обращения превышает допустимый размер.");
        }
        String mime = photo.getContentType() == null
            ? "" : photo.getContentType().toLowerCase(Locale.ROOT);
        String extension = PHOTO_EXTENSIONS.get(mime);
        if (extension == null) {
            throw DomainException.unsupportedMediaType(
                "RESIDENT_ISSUE_PHOTO_FORMAT", "Поддерживаются JPEG, PNG и WebP.");
        }
        MediaStorageService.StagedUpload staged;
        try {
            staged = storage.stage(issue.getId(), extension, photo.getInputStream(), maxPhotoBytes);
        } catch (IOException exception) {
            throw new DomainException(org.springframework.http.HttpStatus.BAD_REQUEST,
                "RESIDENT_ISSUE_PHOTO_READ_FAILED",
                "Не удалось прочитать фотографию.", exception);
        }
        verifyImageSignature(mime, staged.signaturePrefix());
        MediaStorageObject object = new MediaStorageObject();
        object.setStorageKey(staged.key());
        object.setStorageBackend(storage.currentBackend());
        object.setStatus(StorageObjectStatus.STAGING);
        object.setExpectedSha256(staged.sha256());
        object.setExpectedSizeBytes(staged.sizeBytes());
        object.setCreatedAt(Instant.now());
        object.setNextAttemptAt(object.getCreatedAt());
        repository.save(object);
        issue.setPhotoStorageObject(object);
        issue.setPhotoMimeType(mime);
        issue.setPhotoSizeBytes(staged.sizeBytes());
        repository.flush();
        afterCommit(() -> storageFinalizer.finalizeObject(object.getId()));
    }

    private boolean publicEvidenceVisible(Settlement settlement) {
        return settlement.getPublicVisibilityProfile() == PublicVisibilityProfile.STATUS_EVIDENCE
            || settlement.getPublicVisibilityProfile() == PublicVisibilityProfile.FULL;
    }

    private void verifyImageSignature(String mime, byte[] prefix) {
        boolean valid = switch (mime) {
            case "image/jpeg" -> prefix.length >= 3
                && (prefix[0] & 0xff) == 0xff
                && (prefix[1] & 0xff) == 0xd8
                && (prefix[2] & 0xff) == 0xff;
            case "image/png" -> prefix.length >= 8
                && HexFormat.of().formatHex(prefix, 0, 8).equals("89504e470d0a1a0a");
            case "image/webp" -> prefix.length >= 12
                && new String(prefix, 0, 4,
                    java.nio.charset.StandardCharsets.US_ASCII).equals("RIFF")
                && new String(prefix, 8, 4,
                    java.nio.charset.StandardCharsets.US_ASCII).equals("WEBP");
            default -> false;
        };
        if (!valid) {
            throw DomainException.unsupportedMediaType(
                "RESIDENT_ISSUE_PHOTO_SIGNATURE",
                "Содержимое файла не соответствует формату изображения.");
        }
    }

    private void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(
            new TransactionSynchronization() {
                @Override public void afterCommit() { action.run(); }
            });
    }

    private String newUniquePublicCode() {
        for (int attempt = 0; attempt < 8; attempt++) {
            byte[] value = new byte[6];
            random.nextBytes(value);
            String code = "SN-" + HexFormat.of().formatHex(value).toUpperCase(Locale.ROOT);
            if (issues.byPublicCode(code).isEmpty()) return code;
        }
        throw DomainException.conflict(
            "RESIDENT_ISSUE_CODE_EXHAUSTED",
            "Не удалось сформировать публичный номер обращения. Повторите отправку.");
    }

    private int count(List<ResidentIssueView> values, ResidentIssueStatus status) {
        return (int) values.stream().filter(item -> item.status() == status).count();
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizeCode(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "admin" : username;
    }

    public record PhotoContent(Resource resource, String mimeType, long size, String code) {
    }
}
