package com.snowops.model;

import com.snowops.common.DomainEnums.RecoveryPackageStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@Entity
@Table(name = "recovery_packages")
@Getter @Setter @NoArgsConstructor
public class RecoveryPackage extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", nullable = false)
    private Settlement settlement;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_session_id", nullable = false)
    private WorkSession workSession;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "corrective_session_id")
    private WorkSession correctiveSession;

    @Column(name = "schema_version", nullable = false, length = 80)
    private String schemaVersion;

    @Column(name = "payload_sha256", nullable = false, length = 64)
    private String payloadSha256;

    @Column(name = "payload_ciphertext", columnDefinition = "text")
    private String payloadCiphertext;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "storage_object_id")
    private MediaStorageObject storageObject;

    @Column(name = "storage_key", length = 1000)
    private String storageKey;

    @Column(name = "storage_backend", length = 20)
    private String storageBackend;

    @Column(name = "payload_hmac_sha256", length = 64)
    private String payloadHmacSha256;

    @Column(nullable = false, length = 40)
    private String provenance = "UNVERIFIED_IMPORT";

    @Column(name = "payload_size_bytes", nullable = false)
    private long payloadSizeBytes;

    @Column(name = "gps_points_count", nullable = false)
    private int gpsPointsCount;

    @Column(name = "media_items_count", nullable = false)
    private int mediaItemsCount;

    @Column(name = "lifecycle_command_present", nullable = false)
    private boolean lifecycleCommandPresent;

    @Column(name = "exported_at")
    private Instant exportedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private RecoveryPackageStatus status = RecoveryPackageStatus.QUARANTINED;

    @Column(name = "imported_by", nullable = false, length = 255)
    private String importedBy;

    @Column(name = "decided_by", length = 255)
    private String decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_reason", length = 2000)
    private String decisionReason;

    @Column(name = "content_expires_at", nullable = false)
    private Instant contentExpiresAt;

    @Column(name = "review_due_at", nullable = false)
    private Instant reviewDueAt;

    @Column(name = "hard_expire_at", nullable = false)
    private Instant hardExpireAt;

    @Column(name = "legal_hold", nullable = false)
    private boolean legalHold;

    @Column(name = "purged_at")
    private Instant purgedAt;

    @Column(name = "purged_by", length = 255)
    private String purgedBy;

    @Column(name = "purge_reason", length = 1000)
    private String purgeReason;

    @Column(name = "content_revision", nullable = false)
    private int contentRevision = 1;

    @Column(name = "restored_at")
    private Instant restoredAt;

    @Column(name = "restored_by", length = 255)
    private String restoredBy;

    @Column(name = "storage_repair_count", nullable = false)
    private int storageRepairCount;

    @Column(name = "last_storage_repair_at")
    private Instant lastStorageRepairAt;

    @Column(name = "last_storage_repair_by", length = 255)
    private String lastStorageRepairBy;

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
