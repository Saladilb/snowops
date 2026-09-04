package com.snowops.model;

import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.ClaimStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "cost_calculations")
@Getter
@Setter
@NoArgsConstructor
public class CostCalculation extends BaseEntity {
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_session_id", nullable = false, unique = true)
    private WorkSession workSession;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt;
    @Column(name = "ended_at", nullable = false)
    private Instant endedAt;
    @Column(name = "total_minutes", nullable = false)
    private long totalMinutes;
    @Column(name = "active_movement_minutes", nullable = false)
    private long activeMovementMinutes;
    @Column(name = "stopped_minutes", nullable = false)
    private long stoppedMinutes;
    @Column(name = "billable_minutes", nullable = false)
    private long billableMinutes;
    @Column(name = "hourly_rate_kopecks", nullable = false)
    private long hourlyRateKopecks;
    @Column(name = "min_billable_minutes", nullable = false)
    private int minBillableMinutes;
    @Enumerated(EnumType.STRING)
    @Column(name = "billing_mode", nullable = false, length = 40)
    private BillingMode billingMode = BillingMode.HOURLY;
    @Column(name = "fixed_fee_kopecks", nullable = false)
    private long fixedFeeKopecks;
    @Column(name = "rounding_minutes", nullable = false)
    private int roundingMinutes;
    @Column(name = "calculated_amount_kopecks", nullable = false)
    private long calculatedAmountKopecks;
    @Column(name = "contractor_claimed_amount_kopecks")
    private Long contractorClaimedAmountKopecks;
    @Column(name = "approved_amount_kopecks")
    private Long approvedAmountKopecks;
    @Enumerated(EnumType.STRING)
    @Column(name = "approval_status", nullable = false, length = 40)
    private ApprovalStatus approvalStatus;
    @Column(length = 2000)
    private String comment;
    @Column(name = "adjustment_reason", length = 2000)
    private String adjustmentReason;
    @Column(name = "night_minutes", nullable = false)
    private long nightMinutes;
    @Column(name = "night_rate_multiplier_bps", nullable = false)
    private int nightRateMultiplierBps = 10000;
    @Enumerated(EnumType.STRING)
    @Column(name = "claim_status", nullable = false, length = 40)
    private ClaimStatus claimStatus = ClaimStatus.NOT_SUBMITTED;
    @Column(name = "contractor_claimed_at")
    private Instant contractorClaimedAt;
    @Column(name = "contractor_claimed_by")
    private String contractorClaimedBy;
    @Column(name = "approval_delta_kopecks")
    private Long approvalDeltaKopecks;
    @Column(name = "approval_basis_calculated_kopecks")
    private Long approvalBasisCalculatedKopecks;
    @Column(name = "first_approved_by")
    private String firstApprovedBy;
    @Column(name = "first_approved_by_user_id")
    private UUID firstApprovedByUserId;
    @Column(name = "first_approved_at")
    private Instant firstApprovedAt;
    @Column(name = "second_approval_required", nullable = false)
    private boolean secondApprovalRequired;
    @Column(name = "second_approved_by")
    private String secondApprovedBy;
    @Column(name = "second_approved_by_user_id")
    private UUID secondApprovedByUserId;
    @Column(name = "second_approved_at")
    private Instant secondApprovedAt;
    @Column(name = "approval_scope_exposure_kopecks", nullable = false)
    private long approvalScopeExposureKopecks;
    @Column(name = "approval_threshold_kopecks")
    private Long approvalThresholdKopecks;
    @Column(name = "split_guard_triggered", nullable = false)
    private boolean splitGuardTriggered;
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
