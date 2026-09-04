package com.snowops.model;

import com.snowops.common.DomainEnums.SeasonAdjustmentCategory;
import com.snowops.common.DomainEnums.SeasonAdjustmentStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

/** Immutable compensating entry for a season that has already been closed. */
@Entity
@Table(name = "season_adjustments")
@Getter @Setter @NoArgsConstructor
public class SeasonAdjustment extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "season_budget_id", nullable = false)
    private SeasonBudget seasonBudget;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private SeasonAdjustmentCategory category;

    @Column(name = "amount_kopecks", nullable = false)
    private long amountKopecks;

    @Column(nullable = false, length = 2000)
    private String reason;

    @Column(name = "reference_text", length = 1000)
    private String referenceText;

    @Column(name = "public_explanation", nullable = false, length = 1000)
    private String publicExplanation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reverses_adjustment_id")
    private SeasonAdjustment reversesAdjustment;

    @Column(name = "created_by", nullable = false, length = 255)
    private String createdBy;

    @Column(name = "created_by_user_id")
    private UUID createdByUserId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private SeasonAdjustmentStatus status = SeasonAdjustmentStatus.APPROVED;

    @Column(name = "reviewed_by", length = 255)
    private String reviewedBy;

    @Column(name = "reviewed_by_user_id")
    private UUID reviewedByUserId;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "review_reason", length = 2000)
    private String reviewReason;

    @Column(name = "approval_scope_exposure_kopecks", nullable = false)
    private long approvalScopeExposureKopecks;

    @Column(name = "approval_threshold_kopecks")
    private Long approvalThresholdKopecks;

    @Column(name = "split_guard_triggered", nullable = false)
    private boolean splitGuardTriggered;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
