package com.snowops.model;

import com.snowops.common.DomainEnums.NotificationChannel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@Entity
@Table(name = "settlement_notification_targets")
@Getter @Setter @NoArgsConstructor
public class SettlementNotificationTarget extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", nullable = false)
    private Settlement settlement;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private NotificationChannel channel;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "destination_ciphertext", nullable = false, columnDefinition = "text")
    private String destinationCiphertext;

    @Column(name = "secret_ciphertext", columnDefinition = "text")
    private String secretCiphertext;

    @Column(name = "destination_mask", nullable = false, length = 255)
    private String destinationMask;

    @Column(name = "destination_fingerprint", nullable = false, length = 64)
    private String destinationFingerprint;

    @Column(name = "event_categories", nullable = false, length = 500)
    private String eventCategories;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "created_by", nullable = false, length = 255)
    private String createdBy;

    @Column(name = "updated_by", nullable = false, length = 255)
    private String updatedBy;

    @Version
    @Column(nullable = false)
    private long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
