package com.snowops.model;

import com.snowops.common.DomainEnums.RecoveryReplacementKind;
import com.snowops.common.DomainEnums.RecoveryReplacementStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Durable two-phase replacement of recovery-package content.
 * The package keeps its current readable object until the replacement object is READY
 * and this row is atomically promoted.
 */
@Entity
@Table(name = "recovery_storage_replacements")
@Getter @Setter @NoArgsConstructor
public class RecoveryStorageReplacement extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recovery_package_id", nullable = false)
    private RecoveryPackage recoveryPackage;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "replacement_storage_object_id", nullable = false)
    private MediaStorageObject replacementStorageObject;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "previous_storage_object_id")
    private MediaStorageObject previousStorageObject;

    @Enumerated(EnumType.STRING)
    @Column(name = "replacement_kind", nullable = false, length = 20)
    private RecoveryReplacementKind replacementKind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RecoveryReplacementStatus status = RecoveryReplacementStatus.PENDING;

    @Column(name = "base_content_revision", nullable = false)
    private int baseContentRevision;

    @Column(name = "initiated_by", nullable = false, length = 255)
    private String initiatedBy;

    @Column(name = "initiated_at", nullable = false)
    private Instant initiatedAt;

    @Column(name = "promoted_at")
    private Instant promotedAt;

    @Column(name = "superseded_at")
    private Instant supersededAt;

    @Column(name = "superseded_by", length = 255)
    private String supersededBy;

    @Column(name = "supersede_reason", length = 1000)
    private String supersedeReason;

    @Version
    @Column(nullable = false)
    private long version;
}
