package com.snowops.model;

import com.snowops.common.DomainEnums.BillingMode;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.time.LocalTime;

@Entity
@Table(name = "contractor_rates")
@Getter @Setter @NoArgsConstructor
public class ContractorRate extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "contractor_id", nullable = false) private Contractor contractor;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "settlement_id") private Settlement settlement;
    @Column(name = "valid_from", nullable = false) private Instant validFrom;
    @Column(name = "valid_to") private Instant validTo;
    @Enumerated(EnumType.STRING) @Column(name = "billing_mode", nullable = false, length = 40) private BillingMode billingMode;
    @Column(name = "hourly_rate_kopecks", nullable = false) private long hourlyRateKopecks;
    @Column(name = "fixed_fee_kopecks", nullable = false) private long fixedFeeKopecks;
    @Column(name = "min_billable_minutes", nullable = false) private int minBillableMinutes;
    @Column(name = "rounding_minutes", nullable = false) private int roundingMinutes;
    @Column(name = "night_rate_multiplier_bps", nullable = false) private int nightRateMultiplierBps = 10000;
    @Column(name = "night_starts_at", nullable = false) private LocalTime nightStartsAt = LocalTime.of(22, 0);
    @Column(name = "night_ends_at", nullable = false) private LocalTime nightEndsAt = LocalTime.of(6, 0);
    @Column(nullable = false) private boolean active = true;
    @Version @Column(nullable = false) private long version;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;
}
