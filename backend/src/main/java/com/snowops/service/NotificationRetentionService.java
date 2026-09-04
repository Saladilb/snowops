package com.snowops.service;

import com.snowops.data.NotificationEventRepository;
import com.snowops.data.NotificationOutboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/** Bounds operational notification history and removes sensitive payloads after their support window. */
@Service
public class NotificationRetentionService {
    private final NotificationEventRepository events;
    private final NotificationOutboxRepository outbox;
    private final SnowOpsTime time;
    private final int terminalDays;
    private final int failedPayloadDays;
    private final int failedMetadataDays;
    private final int batchSize;
    private final int maxBatches;

    public NotificationRetentionService(NotificationEventRepository events, NotificationOutboxRepository outbox,
                                        SnowOpsTime time,
                                        @Value("${snowops.notifications.terminal-retention-days:90}") int terminalDays,
                                        @Value("${snowops.notifications.failed-payload-retention-days:30}") int failedPayloadDays,
                                        @Value("${snowops.notifications.failed-metadata-retention-days:365}") int failedMetadataDays,
                                        @Value("${snowops.notifications.retention-batch-size:500}") int batchSize,
                                        @Value("${snowops.notifications.retention-max-batches:20}") int maxBatches) {
        this.events = events;
        this.outbox = outbox;
        this.time = time;
        this.terminalDays = Math.max(7, terminalDays);
        this.failedPayloadDays = Math.max(1, failedPayloadDays);
        this.failedMetadataDays = Math.max(this.failedPayloadDays, failedMetadataDays);
        this.batchSize = Math.max(10, Math.min(5000, batchSize));
        this.maxBatches = Math.max(1, Math.min(200, maxBatches));
    }

    @Scheduled(cron = "${snowops.notifications.retention-cron:0 23 4 * * *}")
    @Transactional
    public void apply() {
        Instant now = time.now();
        Instant terminalCutoff = now.minus(Duration.ofDays(terminalDays));
        Instant failedCutoff = now.minus(Duration.ofDays(failedPayloadDays));
        Instant failedMetadataCutoff = now.minus(Duration.ofDays(failedMetadataDays));
        drain(() -> outbox.purgeTerminalBefore(terminalCutoff, batchSize));
        drain(() -> events.purgeExpandedBefore(terminalCutoff, batchSize));
        drain(() -> outbox.redactFailedBefore(failedCutoff, now, batchSize));
        drain(() -> events.redactFailedBefore(failedCutoff, now, batchSize));
        drain(() -> outbox.purgeRedactedFailedBefore(failedMetadataCutoff, batchSize));
        drain(() -> events.purgeRedactedFailedBefore(failedMetadataCutoff, batchSize));
    }

    private void drain(java.util.function.IntSupplier operation) {
        for (int index = 0; index < maxBatches; index++) {
            if (operation.getAsInt() < batchSize) return;
        }
    }
}
