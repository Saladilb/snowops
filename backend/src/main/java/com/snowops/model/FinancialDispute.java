package com.snowops.model;

import com.snowops.common.DomainEnums.FinancialDisputeStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@Entity
@Table(name = "financial_disputes")
@Getter @Setter @NoArgsConstructor
public class FinancialDispute extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "work_session_id", nullable = false) private WorkSession workSession;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40) private FinancialDisputeStatus status = FinancialDisputeStatus.OPEN;
    @Column(name = "claimed_amount_kopecks", nullable = false) private long claimedAmountKopecks;
    @Column(name = "raised_by", nullable = false) private String raisedBy;
    @Column(nullable = false, length = 2000) private String reason;
    @Column(length = 2000) private String resolution;
    @Column(name = "resolved_amount_kopecks") private Long resolvedAmountKopecks;
    @Column(name = "resolved_by") private String resolvedBy;
    @Column(name = "resolved_at") private Instant resolvedAt;
    @Version @Column(nullable = false) private long version;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;
}
