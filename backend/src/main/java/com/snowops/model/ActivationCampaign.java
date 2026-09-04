package com.snowops.model;

import com.snowops.common.DomainEnums.ActivationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@Entity
@Table(name = "activation_campaigns")
@Getter
@Setter
@NoArgsConstructor
public class ActivationCampaign extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", nullable = false)
    private Settlement settlement;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private ActivationStatus status = ActivationStatus.SETUP;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "first_session_id")
    private WorkSession firstSession;

    @Column(name = "source", nullable = false, length = 80)
    private String source = "DIRECT";

    @Column(name = "created_by", nullable = false, length = 255)
    private String createdBy;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "interest_confirmed_at")
    private Instant interestConfirmedAt;

    @Column(name = "contracted_at")
    private Instant contractedAt;

    @Column(name = "converted_at")
    private Instant convertedAt;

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
