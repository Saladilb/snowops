package com.snowops.service;

import com.snowops.data.NotificationEventRepository;
import com.snowops.data.NotificationEventRepository.Event;
import com.snowops.data.NotificationOutboxRepository;
import com.snowops.data.NotificationSettingsRepository;
import com.snowops.model.SettlementNotificationTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class NotificationFanoutService {
    private static final Logger log = LoggerFactory.getLogger(NotificationFanoutService.class);
    private final NotificationEventRepository events;
    private final NotificationOutboxRepository outbox;
    private final NotificationSettingsRepository targets;
    private final NotificationSettingsService settings;
    private final SensitiveDataCipher cipher;
    private final SnowOpsTime time;
    private final TransactionTemplate requiresNew;
    private final String workerId = "notification-fanout-" + UUID.randomUUID();
    private final int batchSize;
    private final int maxAttempts;
    private final long leaseSeconds;

    public NotificationFanoutService(NotificationEventRepository events, NotificationOutboxRepository outbox,
                                     NotificationSettingsRepository targets, NotificationSettingsService settings,
                                     SensitiveDataCipher cipher, SnowOpsTime time,
                                     PlatformTransactionManager transactionManager,
                                     @Value("${snowops.notifications.fanout-batch-size:100}") int batchSize,
                                     @Value("${snowops.notifications.fanout-max-attempts:8}") int maxAttempts,
                                     @Value("${snowops.notifications.fanout-lease-seconds:120}") long leaseSeconds) {
        this.events = events;
        this.outbox = outbox;
        this.targets = targets;
        this.settings = settings;
        this.cipher = cipher;
        this.time = time;
        this.batchSize = Math.max(1, Math.min(500, batchSize));
        this.maxAttempts = Math.max(1, maxAttempts);
        this.leaseSeconds = Math.max(60, leaseSeconds);
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(fixedDelayString = "${snowops.notifications.fanout-delay-ms:3000}",
        initialDelayString = "${snowops.notifications.fanout-initial-delay-ms:10000}")
    public void fanout() {
        for (int i = 0; i < batchSize; i++) {
            Instant now = time.now();
            UUID id = requiresNew.execute(tx -> {
                List<UUID> claimed = events.claimDue(now, 1, workerId, now.plusSeconds(leaseSeconds));
                return claimed.isEmpty() ? null : claimed.get(0);
            });
            if (id == null) return;
            expand(id);
        }
    }

    private void expand(UUID id) {
        Event event = requiresNew.execute(tx -> events.claimed(id, workerId, time.now()).orElse(null));
        if (event == null) return;
        try {
            List<UUID> enabled = event.settlementId() == null ? List.of()
                : requiresNew.execute(tx -> targets.enabledTargetIds(event.settlementId()));
            if (enabled == null) enabled = List.of();
            for (UUID targetId : enabled) expandTarget(event, targetId);
            requiresNew.executeWithoutResult(tx -> events.markExpanded(event.id(), workerId, time.now()));
        } catch (RuntimeException exception) {
            String error = limit(exception.getMessage());
            requiresNew.executeWithoutResult(tx -> events.markFailed(event.id(), workerId, error, maxAttempts, time.now()));
            log.warn("Notification event {} fan-out failed: {}", event.id(), error);
        }
    }

    private void expandTarget(Event event, UUID targetId) {
        String deliveryKey = sha256(event.id() + "|" + targetId);
        try {
            requiresNew.executeWithoutResult(tx -> {
                SettlementNotificationTarget target = targets.enabledForFanoutForShare(targetId, event.settlementId())
                    .orElse(null);
                if (target == null || !settings.accepts(target, event.category())) return;
                String destination = settings.destination(target);
                String secret = settings.targetSecret(target);
                outbox.enqueue(UUID.randomUUID(), event.settlementId(), event.workSessionId(), event.operationId(),
                    target.getId(), target.getVersion(), target.getChannel().name(), target.getDestinationMask(),
                    cipher.encryptString(destination), secret == null || secret.isBlank() ? null : cipher.encryptString(secret),
                    event.eventType(), event.payloadJson(), deliveryKey, time.now());
            });
        } catch (RuntimeException exception) {
            String error = "Получатель недоступен при формировании доставки: " + limit(exception.getMessage());
            requiresNew.executeWithoutResult(tx -> targets.enabledForFanoutForShare(targetId, event.settlementId())
                .ifPresent(target -> outbox.enqueueFailedTarget(UUID.randomUUID(), event.settlementId(),
                    event.workSessionId(), event.operationId(), target.getId(), target.getVersion(),
                    target.getChannel().name(), target.getDestinationMask(), event.eventType(), event.payloadJson(),
                    error, deliveryKey, time.now())));
        }
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private String limit(String value) {
        if (value == null) return "Unknown fan-out error";
        return value.length() <= 1800 ? value : value.substring(0, 1800);
    }
}
