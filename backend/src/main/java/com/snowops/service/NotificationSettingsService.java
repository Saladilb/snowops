package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.NotificationChannel;
import com.snowops.common.DomainEnums.NotificationEventCategory;
import com.snowops.common.DomainEnums.NotificationStatus;
import com.snowops.common.DomainException;
import com.snowops.common.VersionGuard;
import com.snowops.data.NotificationSettingsRepository;
import com.snowops.model.Settlement;
import com.snowops.model.SettlementNotificationTarget;
import com.snowops.web.OperationalApiModels.NotificationDeliveryView;
import com.snowops.web.OperationalApiModels.NotificationQueueSummaryView;
import com.snowops.web.OperationalApiModels.NotificationTargetRequest;
import com.snowops.web.OperationalApiModels.NotificationTargetView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class NotificationSettingsService {
    private final NotificationSettingsRepository repository;
    private final SnowOpsRepository snowOps;
    private final SensitiveDataCipher cipher;
    private final OutboundEndpointPolicy endpointPolicy;
    private final AuditService audit;
    private final SnowOpsTime time;

    public NotificationSettingsService(NotificationSettingsRepository repository, SnowOpsRepository snowOps,
                                       SensitiveDataCipher cipher, OutboundEndpointPolicy endpointPolicy,
                                       AuditService audit, SnowOpsTime time) {
        this.repository = repository;
        this.snowOps = snowOps;
        this.cipher = cipher;
        this.endpointPolicy = endpointPolicy;
        this.audit = audit;
        this.time = time;
    }

    @Transactional(readOnly = true)
    public List<NotificationTargetView> list(UUID settlementId) {
        snowOps.require(Settlement.class, settlementId);
        return repository.targets(settlementId).stream().map(this::view).toList();
    }

    @Transactional
    public NotificationTargetView create(UUID settlementId, NotificationTargetRequest request, String username) {
        Settlement settlement = snowOps.requireSettlementForUpdate(settlementId);
        String destination = requireDestination(request.channel(), request.destination());
        String secret = resolveSecret(request.channel(), request.secret(), null);
        SettlementNotificationTarget target = new SettlementNotificationTarget();
        target.setSettlement(settlement);
        target.setChannel(request.channel());
        apply(target, request, destination, secret, username);
        target.setCreatedBy(actor(username));
        repository.save(target);
        snowOps.flush();
        audit.settlement(settlement, AuditEventType.NOTIFICATION_TARGET_UPDATED, actor(username), "ADMIN",
            "Добавлен получатель уведомлений «" + target.getName() + "» (" + target.getChannel() + ").");
        return view(target);
    }

    @Transactional
    public NotificationTargetView update(UUID id, NotificationTargetRequest request, String username) {
        SettlementNotificationTarget target = repository.requireForUpdate(id);
        VersionGuard.require(request.expectedVersion(), target.getVersion(), "настройки уведомлений");
        if (target.getChannel() != request.channel()) {
            throw DomainException.badRequest("NOTIFICATION_CHANNEL_IMMUTABLE",
                "Тип канала нельзя изменить. Создайте нового получателя.");
        }
        String oldFingerprint = target.getDestinationFingerprint();
        String destination = request.destination() == null || request.destination().isBlank()
            ? cipher.decryptString(target.getDestinationCiphertext())
            : requireDestination(request.channel(), request.destination());
        String oldSecret = target.getSecretCiphertext() == null ? null : cipher.decryptString(target.getSecretCiphertext());
        String secret = resolveSecret(request.channel(), request.secret(), oldSecret);
        boolean changedSnapshot = !oldFingerprint.equals(sha256(request.channel().name() + '|' + destination))
            || !MessageDigest.isEqual(bytes(oldSecret), bytes(secret));
        if (!request.enabled() || changedSnapshot) {
            cancelPending(target, changedSnapshot ? "TARGET_CONFIGURATION_CHANGED" : "TARGET_DISABLED", username);
        }
        apply(target, request, destination, secret, username);
        snowOps.flush();
        audit.settlement(target.getSettlement(), AuditEventType.NOTIFICATION_TARGET_UPDATED, actor(username), "ADMIN",
            "Обновлён получатель уведомлений «" + target.getName() + "».");
        return view(target);
    }

    @Transactional
    public void disable(UUID id, long expectedVersion, String username) {
        SettlementNotificationTarget target = repository.requireForUpdate(id);
        VersionGuard.require(expectedVersion, target.getVersion(), "настройки уведомлений");
        cancelPending(target, "TARGET_DISABLED", username);
        target.setEnabled(false);
        target.setUpdatedBy(actor(username));
        snowOps.flush();
        audit.settlement(target.getSettlement(), AuditEventType.NOTIFICATION_TARGET_UPDATED, actor(username), "ADMIN",
            "Отключён получатель уведомлений «" + target.getName() + "».");
    }

    @Transactional(readOnly = true)
    public NotificationQueueSummaryView deliverySummary(UUID settlementId) {
        var counts = repository.deliveryCounts(settlementId);
        return new NotificationQueueSummaryView(counts.pending(), counts.retry(), counts.sending(), counts.failed(),
            counts.delivered(), counts.cancelled(), counts.total());
    }

    @Transactional(readOnly = true)
    public List<NotificationDeliveryView> deliveries(UUID settlementId, NotificationStatus status, int limit) {
        snowOps.require(Settlement.class, settlementId);
        return repository.deliveries(settlementId, status, limit).stream().map(row -> new NotificationDeliveryView(
            row.id(), row.settlementId(), row.targetId(), NotificationChannel.valueOf(row.channel()),
            row.destinationMask(), row.eventType(), NotificationStatus.valueOf(row.status()), row.attempts(),
            row.nextAttemptAt(), row.sendStartedAt(), row.deliveredAt(), row.lastError(), row.cancelledAt(), row.cancelledReason(),
            row.createdAt(), row.payloadRedacted(), row.payloadRedactedAt(), row.deadLetteredAt(), row.deadLetterReason(),
            row.replayedFromId(), row.replaySequence(), row.replayCount(), row.lastReplayedAt(), row.lastReplayedBy())).toList();
    }

    @Transactional
    public void retry(UUID settlementId, UUID deliveryId, String username) {
        Settlement settlement = snowOps.require(Settlement.class, settlementId);
        NotificationSettingsRepository.RetryCandidate delivery = repository.retryCandidate(deliveryId, settlementId);
        if (!"FAILED".equals(delivery.status()) || delivery.targetId() == null || delivery.payloadRedacted()) {
            throw DomainException.conflict("NOTIFICATION_RETRY_NOT_AVAILABLE",
                "Повтор доступен только для неуспешной доставки действующего получателя с сохранённым payload.");
        }
        SettlementNotificationTarget target = repository.requireForUpdate(delivery.targetId());
        if (!target.isEnabled() || !target.getSettlement().getId().equals(settlementId)) {
            throw DomainException.conflict("NOTIFICATION_TARGET_DISABLED",
                "Получатель отключён. Включите или настройте его перед повтором.");
        }
        String destination = destination(target);
        String secret = targetSecret(target);
        String currentActor = actor(username);
        UUID replayId = repository.replayWithCurrentTarget(deliveryId, settlementId, target.getId(), target.getVersion(),
            target.getChannel().name(), target.getDestinationMask(), cipher.encryptString(destination),
            secret == null ? null : cipher.encryptString(secret), currentActor, time.now());
        audit.settlement(settlement, AuditEventType.NOTIFICATION_DELIVERY_RETRIED, currentActor, "ADMIN",
            "Для DLQ-доставки " + deliveryId + " создан новый повтор " + replayId
                + " с актуальной версией настройки получателя.");
    }

    public String destination(SettlementNotificationTarget target) {
        String destination = cipher.decryptString(target.getDestinationCiphertext());
        if (target.getChannel() == NotificationChannel.WEBHOOK) {
            return endpointPolicy.requireAllowedWebhook(destination).toString();
        }
        return destination;
    }

    public String targetSecret(SettlementNotificationTarget target) {
        String secret = target.getSecretCiphertext() == null ? null : cipher.decryptString(target.getSecretCiphertext());
        return resolveSecret(target.getChannel(), secret, null);
    }

    public boolean accepts(SettlementNotificationTarget target, NotificationEventCategory category) {
        return categories(target.getEventCategories()).contains(category);
    }

    private void apply(SettlementNotificationTarget target, NotificationTargetRequest request,
                       String destination, String secret, String username) {
        target.setName(request.name().trim());
        target.setDestinationCiphertext(cipher.encryptString(destination));
        target.setDestinationMask(mask(request.channel(), destination));
        target.setDestinationFingerprint(sha256(request.channel().name() + '|' + destination));
        target.setSecretCiphertext(secret == null ? null : cipher.encryptString(secret));
        target.setEventCategories(joinCategories(request.eventCategories()));
        target.setEnabled(request.enabled());
        target.setUpdatedBy(actor(username));
    }

    private void cancelPending(SettlementNotificationTarget target, String reason, String username) {
        int cancelled = repository.cancelPendingForTarget(target.getId(), reason, time.now());
        if (cancelled > 0) {
            audit.settlement(target.getSettlement(), AuditEventType.NOTIFICATION_DELIVERY_CANCELLED,
                actor(username), "ADMIN", "Отменено ожидающих доставок: " + cancelled
                    + "; получатель «" + target.getName() + "»; причина=" + reason + ".");
        }
    }

    private String resolveSecret(NotificationChannel channel, String requested, String existing) {
        String secret = requested == null || requested.isBlank() ? existing : requested.trim();
        if (channel == NotificationChannel.WEBHOOK && (secret == null || secret.length() < 32)) {
            throw DomainException.badRequest("WEBHOOK_SECRET_REQUIRED",
                "Для webhook укажите индивидуальный HMAC-секрет длиной не менее 32 символов.");
        }
        if (secret != null && secret.length() > 2000) {
            throw DomainException.badRequest("WEBHOOK_SECRET_TOO_LONG", "HMAC-секрет слишком длинный.");
        }
        return secret;
    }

    private String requireDestination(NotificationChannel channel, String value) {
        if (value == null || value.isBlank()) {
            throw DomainException.badRequest("NOTIFICATION_DESTINATION_REQUIRED", "Укажите получателя уведомлений.");
        }
        String destination = value.trim();
        if (destination.length() > 2000) {
            throw DomainException.badRequest("NOTIFICATION_DESTINATION_TOO_LONG", "Адрес получателя слишком длинный.");
        }
        if (channel == NotificationChannel.WEBHOOK) {
            URI uri = endpointPolicy.requireAllowedWebhook(destination);
            return uri.toString();
        }
        if (!destination.matches("-?[0-9]{5,30}")) {
            throw DomainException.badRequest("TELEGRAM_CHAT_ID_INVALID", "Telegram chat ID должен состоять из цифр.");
        }
        return destination;
    }

    private String joinCategories(List<NotificationEventCategory> values) {
        EnumSet<NotificationEventCategory> categories = values == null || values.isEmpty()
            ? EnumSet.allOf(NotificationEventCategory.class) : EnumSet.copyOf(values);
        return categories.stream().map(Enum::name).sorted().reduce((left, right) -> left + ',' + right).orElse("");
    }

    private EnumSet<NotificationEventCategory> categories(String raw) {
        EnumSet<NotificationEventCategory> result = EnumSet.noneOf(NotificationEventCategory.class);
        if (raw == null || raw.isBlank()) return EnumSet.allOf(NotificationEventCategory.class);
        Arrays.stream(raw.split(",")).map(String::trim).filter(value -> !value.isBlank())
            .map(NotificationEventCategory::valueOf).forEach(result::add);
        return result;
    }

    private NotificationTargetView view(SettlementNotificationTarget target) {
        return new NotificationTargetView(target.getId(), target.getSettlement().getId(), target.getChannel(),
            target.getName(), target.getDestinationMask(), List.copyOf(categories(target.getEventCategories())),
            target.isEnabled(), target.getUpdatedBy(), target.getUpdatedAt(), target.getVersion());
    }

    private String mask(NotificationChannel channel, String destination) {
        if (channel == NotificationChannel.TELEGRAM) {
            return destination.length() <= 4 ? "••••" : "••••" + destination.substring(destination.length() - 4);
        }
        URI uri = URI.create(destination);
        String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
        return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getHost() + port + "/•••";
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private byte[] bytes(String value) {
        return value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
    }

    private String actor(String value) { return value == null || value.isBlank() ? "system" : value.trim(); }
}
