package com.snowops.model;

import com.snowops.common.DomainEnums.SeasonStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "season_budgets")
@Getter @Setter @NoArgsConstructor
public class SeasonBudget extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "settlement_id", nullable = false) private Settlement settlement;
    @Column(name = "season_start", nullable = false) private LocalDate seasonStart;
    @Column(name = "season_end", nullable = false) private LocalDate seasonEnd;
    @Column(name = "budget_kopecks", nullable = false) private long budgetKopecks;
    @Column(name = "warning_threshold_percent", nullable = false) private int warningThresholdPercent = 80;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40) private SeasonStatus status = SeasonStatus.DRAFT;
    @Column(name = "activated_at") private Instant activatedAt;
    @Column(name = "activated_by") private String activatedBy;
    @Column(name = "closed_at") private Instant closedAt;
    @Column(name = "closed_by") private String closedBy;
    @Column(name = "close_reason", length = 2000) private String closeReason;
    @Column(name = "close_snapshot_at") private Instant closeSnapshotAt;
    @Column(name = "close_snapshot_source", length = 40) private String closeSnapshotSource;
    @Column(name = "close_published_sessions") private Integer closePublishedSessions;
    @Column(name = "close_completed_operations") private Integer closeCompletedOperations;
    @Column(name = "close_total_billable_minutes") private Long closeTotalBillableMinutes;
    @Column(name = "close_total_calculated_amount_kopecks") private Long closeTotalCalculatedAmountKopecks;
    @Column(name = "close_total_approved_amount_kopecks") private Long closeTotalApprovedAmountKopecks;
    @Column(name = "close_total_material_amount_kopecks") private Long closeTotalMaterialAmountKopecks;
    @Column(name = "close_total_operation_spend_kopecks") private Long closeTotalOperationSpendKopecks;
    @Column(name = "close_priority_coverage_percent") private Double closePriorityCoveragePercent;
    @Column(name = "close_residential_coverage_percent") private Double closeResidentialCoveragePercent;
    @Column(name = "close_incident_count") private Integer closeIncidentCount;
    @Column(name = "close_homes_count") private Integer closeHomesCount;
    @Column(name = "close_first_published_at") private Instant closeFirstPublishedAt;
    @Column(name = "close_last_published_at") private Instant closeLastPublishedAt;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "copied_from_id") private SeasonBudget copiedFrom;
    @Version @Column(nullable = false) private long version;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;
}
