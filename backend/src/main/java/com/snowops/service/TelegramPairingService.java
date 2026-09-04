package com.snowops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.NotificationChannel;
import com.snowops.common.DomainEnums.NotificationEventCategory;
import com.snowops.common.DomainException;
import com.snowops.data.ActivationRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.Settlement;
import com.snowops.model.SettlementNotificationTarget;
import com.snowops.model.TelegramPairingToken;
import com.snowops.web.ActivationApiModels.TelegramPairingView;
import com.snowops.web.ActivationApiModels.TelegramWebhookResult;
import com.snowops.web.OperationalApiModels.NotificationTargetRequest;
import com.snowops.web.OperationalApiModels.NotificationTargetView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class TelegramPairingService {
    private static final long PAIRING_TTL_SECONDS = 30 * 60L;
    private static final String PREFIX = "snowops_";

    private final ActivationRepository activations;
    private final SnowOpsRepository repository;
    private final NotificationSettingsService notificationSettings;
    private final NotificationService notifications;
    private final AuditService audit;
    private final SnowOpsTime time;
    private final SecureRandom random = new SecureRandom();
    private final String botUsername;
    private final String botToken;
    private final String webhookSecret;

    public TelegramPairingService(ActivationRepository activations,
                                  SnowOpsRepository repository,
                                  NotificationSettingsService notificationSettings,
                                  NotificationService notifications,
                                  AuditService audit,
                                  SnowOpsTime time,
                                  @Value("${snowops.notifications.telegram.bot-username:}") String botUsername,
                                  @Value("${snowops.notifications.telegram.bot-token:}") String botToken,
                                  @Value("${snowops.notifications.telegram.webhook-secret:}") String webhookSecret) {
        this.activations = activations;
        this.repository = repository;
        this.notificationSettings = notificationSettings;
        this.notifications = notifications;
        this.audit = audit;
        this.time = time;
        this.botUsername = normalizeBotUsername(botUsername);
        this.botToken = botToken == null ? "" : botToken.trim();
        this.webhookSecret = webhookSecret == null ? "" : webhookSecret.trim();
    }

    @Transactional(readOnly = true)
    public TelegramPairingView status(UUID settlementId) {
        repository.require(Settlement.class, settlementId);
        NotificationTargetView telegram = enabledTelegramTarget(settlementId);
        TelegramPairingToken latest = activations.latestPairing(settlementId).orElse(null);
        return new TelegramPairingView(configured(), telegram != null, null,
            telegram == null ? null : telegram.destinationMask(), latest == null ? null : latest.getExpiresAt());
    }

    @Transactional
    public TelegramPairingView generate(UUID settlementId, String username) {
        if (!configured()) {
            throw DomainException.conflict("TELEGRAM_PAIRING_NOT_CONFIGURED",
                "Для подключения Telegram настройте bot token, bot username и webhook secret.");
        }
        Settlement settlement = repository.requireSettlementForUpdate(settlementId);
        NotificationTargetView existing = enabledTelegramTarget(settlementId);
        if (existing != null) {
            return new TelegramPairingView(true, true, null, existing.destinationMask(), null);
        }
        Instant now = time.now();
        activations.expireUnusedPairingTokens(settlementId, now);
        String raw = token();
        TelegramPairingToken pairing = new TelegramPairingToken();
        pairing.setSettlement(settlement);
        pairing.setTokenHash(sha256(raw));
        pairing.setCreatedBy(actor(username));
        pairing.setExpiresAt(now.plusSeconds(PAIRING_TTL_SECONDS));
        repository.save(pairing);
        repository.flush();
        return new TelegramPairingView(true, false,
            "https://t.me/" + botUsername + "?start=" + PREFIX + raw,
            null, pairing.getExpiresAt());
    }

    @Transactional
    public TelegramWebhookResult handleWebhook(String providedSecret, JsonNode update) {
        if (!configured() || !constantTimeEquals(webhookSecret, providedSecret)) {
            throw DomainException.forbidden("TELEGRAM_WEBHOOK_FORBIDDEN", "Telegram webhook secret не совпадает.");
        }
        JsonNode message = update == null ? null : update.path("message");
        if (message == null || message.isMissingNode()) {
            return new TelegramWebhookResult(false, "Обновление не содержит сообщения.");
        }
        String text = message.path("text").asText("").trim();
        String raw = extractToken(text);
        if (raw == null) {
            return new TelegramWebhookResult(false, "Команда не содержит pairing token.");
        }
        String hash = sha256(raw);
        TelegramPairingToken reference = activations.token(hash).orElse(null);
        if (reference == null) {
            return new TelegramWebhookResult(false, "Pairing token не найден.");
        }
        Settlement settlement = repository.requireSettlementForUpdate(reference.getSettlement().getId());
        TelegramPairingToken pairing = activations.tokenForUpdate(hash).orElse(null);
        if (pairing == null) return new TelegramWebhookResult(false, "Pairing token не найден.");
        if (pairing.getUsedAt() != null) {
            return new TelegramWebhookResult(true, "Telegram уже был подключён по этой ссылке.");
        }
        Instant now = time.now();
        if (!pairing.getExpiresAt().isAfter(now)) {
            pairing.setUsedAt(now);
            return new TelegramWebhookResult(false, "Pairing token истёк.");
        }
        String chatId = message.path("chat").path("id").asText("").trim();
        if (!chatId.matches("-?[0-9]{5,30}")) {
            return new TelegramWebhookResult(false, "Telegram chat id отсутствует или некорректен.");
        }
        String telegramUsername = message.path("from").path("username").asText("").trim();
        NotificationTargetView existing = enabledTelegramTarget(settlement.getId());
        if (existing != null) {
            pairing.setNotificationTarget(repository.require(SettlementNotificationTarget.class, existing.id()));
            pairing.setTelegramUsername(telegramUsername.isBlank() ? null : telegramUsername);
            pairing.setUsedAt(now);
            return new TelegramWebhookResult(true, "Telegram уже подключён к этой территории.");
        }
        String display = telegramUsername.isBlank() ? "Telegram председателя" : "Telegram @" + telegramUsername;
        NotificationTargetView target = notificationSettings.create(settlement.getId(), new NotificationTargetRequest(
            NotificationChannel.TELEGRAM,
            display,
            chatId,
            null,
            Arrays.asList(NotificationEventCategory.values()),
            true,
            null), pairing.getCreatedBy());
        pairing.setNotificationTarget(repository.require(SettlementNotificationTarget.class, target.id()));
        pairing.setTelegramUsername(telegramUsername.isBlank() ? null : telegramUsername);
        pairing.setUsedAt(now);
        repository.flush();
        audit.settlement(settlement, AuditEventType.TELEGRAM_PAIRED, pairing.getCreatedBy(), "ADMIN",
            "Telegram подключён через одноразовую ссылку. Получатель=" + target.destinationMask() + ".");
        notifications.queue(settlement, "TELEGRAM_PAIRED", NotificationEventCategory.SYSTEM,
            "SnowOps подключён к Telegram. После первого выезда сюда придёт готовый результат уборки.");
        return new TelegramWebhookResult(true, "Telegram успешно подключён.");
    }

    public boolean configured() {
        return !botUsername.isBlank() && !botToken.isBlank() && webhookSecret.length() >= 32;
    }

    private NotificationTargetView enabledTelegramTarget(UUID settlementId) {
        return notificationSettings.list(settlementId).stream()
            .filter(item -> item.channel() == NotificationChannel.TELEGRAM && item.enabled())
            .findFirst().orElse(null);
    }

    private String extractToken(String text) {
        if (text == null || text.isBlank()) return null;
        String value = text;
        if (value.startsWith("/start")) value = value.substring(6).trim();
        if (!value.startsWith(PREFIX)) return null;
        String raw = value.substring(PREFIX.length());
        return raw.matches("[A-Za-z0-9_-]{32,64}") ? raw : null;
    }

    private String token() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
            (actual == null ? "" : actual).getBytes(StandardCharsets.UTF_8));
    }

    private String normalizeBotUsername(String value) {
        String normalized = value == null ? "" : value.trim();
        return normalized.startsWith("@") ? normalized.substring(1) : normalized;
    }

    private String actor(String value) {
        return value == null || value.isBlank() ? "system" : value;
    }
}
