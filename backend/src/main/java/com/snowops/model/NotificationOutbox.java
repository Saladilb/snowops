package com.snowops.model;

import com.snowops.common.DomainEnums.NotificationChannel;
import com.snowops.common.DomainEnums.NotificationStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_outbox")
@Getter @Setter @NoArgsConstructor
public class NotificationOutbox extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "settlement_id") private Settlement settlement;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "work_session_id") private WorkSession workSession;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "operation_id") private WorkOperation operation;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "target_id") private SettlementNotificationTarget target;
    @Column(name = "target_version") private Long targetVersion;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40) private NotificationChannel channel;
    @Column(nullable = false, length = 1000) private String destination;
    @Column(name = "destination_ciphertext", columnDefinition = "text") private String destinationCiphertext;
    @Column(name = "secret_ciphertext", columnDefinition = "text") private String secretCiphertext;
    @Column(name = "event_type", nullable = false, length = 120) private String eventType;
    @Column(name = "payload_json", nullable = false, columnDefinition = "text") private String payloadJson;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40) private NotificationStatus status = NotificationStatus.PENDING;
    @Column(nullable = false) private int attempts;
    @Column(name = "next_attempt_at", nullable = false) private Instant nextAttemptAt;
    @Column(name = "delivered_at") private Instant deliveredAt;
    @Column(name = "last_error", length = 2000) private String lastError;
    @Column(name = "cancelled_at") private Instant cancelledAt;
    @Column(name = "cancelled_reason", length = 1000) private String cancelledReason;
    @Column(name = "claimed_by", length = 255) private String claimedBy;
    @Column(name = "claimed_until") private Instant claimedUntil;
    @Column(name = "send_started_at") private Instant sendStartedAt;
    @Column(name = "payload_redacted_at") private Instant payloadRedactedAt;
    @Column(name = "dead_lettered_at") private Instant deadLetteredAt;
    @Column(name = "dead_letter_reason", length = 2000) private String deadLetterReason;
    @Column(name = "replayed_from_id") private UUID replayedFromId;
    @Column(name = "replay_sequence", nullable = false) private int replaySequence;
    @Column(name = "replay_count", nullable = false) private int replayCount;
    @Column(name = "last_replayed_at") private Instant lastReplayedAt;
    @Column(name = "last_replayed_by", length = 255) private String lastReplayedBy;
    @Column(name = "idempotency_key", length = 255) private String idempotencyKey;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
}
