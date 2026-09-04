package com.snowops.model;

import com.snowops.common.DomainEnums.StorageObjectStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "media_storage_objects")
@Getter @Setter @NoArgsConstructor
public class MediaStorageObject extends BaseEntity {
    @Column(name = "storage_key", nullable = false, unique = true, length = 1000) private String storageKey;
    @Column(name = "storage_backend", nullable = false, length = 20) private String storageBackend = "LOCAL";
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40) private StorageObjectStatus status = StorageObjectStatus.STAGING;
    @Column(name = "expected_sha256", nullable = false, length = 64) private String expectedSha256;
    @Column(name = "expected_size_bytes", nullable = false) private Long expectedSizeBytes;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "finalized_at") private Instant finalizedAt;
    @Column(name = "delete_requested_at") private Instant deleteRequestedAt;
    @Column(name = "deleted_at") private Instant deletedAt;
    @Column(name = "last_error", length = 2000) private String lastError;
    @Column(name = "claimed_by", length = 255) private String claimedBy;
    @Column(name = "claimed_until") private Instant claimedUntil;
    @Column(nullable = false) private int attempts;
    @Column(name = "next_attempt_at", nullable = false) private Instant nextAttemptAt;
}
