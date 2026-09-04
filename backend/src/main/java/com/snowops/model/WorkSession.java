package com.snowops.model;

import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.common.DomainEnums.GpsHealthStatus;
import com.snowops.common.DomainEnums.BillingMode;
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
@Table(name = "work_sessions")
@Getter
@Setter
@NoArgsConstructor
public class WorkSession extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", nullable = false)
    private Settlement settlement;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "operation_id")
    private WorkOperation operation;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "weather_event_id")
    private WeatherEvent weatherEvent;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cleaning_plan_id")
    private CleaningPlan cleaningPlan;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "contractor_id")
    private Contractor contractor;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vehicle_id")
    private Vehicle vehicle;
    @Column(name = "cleaning_plan_name_snapshot", length = 255)
    private String cleaningPlanNameSnapshot;
    @Column(name = "cleaning_plan_description_snapshot", length = 2000)
    private String cleaningPlanDescriptionSnapshot;
    @Column(name = "contractor_name_snapshot", length = 255)
    private String contractorNameSnapshot;
    @Column(name = "vehicle_name_snapshot", length = 255)
    private String vehicleNameSnapshot;
    @Column(name = "vehicle_plate_snapshot", length = 32)
    private String vehiclePlateSnapshot;
    @Column(name = "driver_name")
    private String driverName;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private WorkSessionStatus status;
    @Enumerated(EnumType.STRING)
    @Column(name = "session_mode", nullable = false, length = 16)
    private WorkSessionMode sessionMode = WorkSessionMode.REAL;
    @Column(nullable = false, length = 1000)
    private String reason;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "ended_at")
    private Instant endedAt;
    @Column(name = "paused_started_at")
    private Instant pausedStartedAt;
    @Column(name = "paused_seconds", nullable = false)
    private long pausedSeconds;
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
    @Column(name = "planned_comment", length = 2000)
    private String plannedComment;
    @Column(name = "driver_comment", length = 2000)
    private String driverComment;
    @Column(name = "admin_comment", length = 2000)
    private String adminComment;
    @Column(name = "public_comment", length = 2000)
    private String publicComment;
    @Column(name = "media_capture_enabled", nullable = false)
    private boolean mediaCaptureEnabled;
    @Column(name = "photo_interval_seconds", nullable = false)
    private int photoIntervalSeconds;
    @Column(name = "video_capture_enabled", nullable = false)
    private boolean videoCaptureEnabled;
    @Column(name = "video_clip_seconds", nullable = false)
    private int videoClipSeconds;
    @Column(name = "video_interval_seconds", nullable = false)
    private int videoIntervalSeconds;
    @Column(name = "driver_token_issued_at")
    private Instant driverTokenIssuedAt;
    @Column(name = "driver_token_expires_at")
    private Instant driverTokenExpiresAt;
    @Column(name = "driver_token_revoked_at")
    private Instant driverTokenRevokedAt;
    @Column(name = "driver_token_version", nullable = false)
    private int driverTokenVersion = 1;
    @Column(name = "driver_consent_accepted_at")
    private Instant driverConsentAcceptedAt;
    @Column(name = "driver_consent_name")
    private String driverConsentName;
    @Column(name = "driver_consent_text_version", length = 40)
    private String driverConsentTextVersion;
    @Column(name = "driver_consent_remote_addr", length = 64)
    private String driverConsentRemoteAddr;
    @Column(name = "driver_input_deadline_at")
    private Instant driverInputDeadlineAt;
    @Column(name = "driver_sync_reported_at")
    private Instant driverSyncReportedAt;
    @Column(name = "driver_sync_confirmed_at")
    private Instant driverSyncConfirmedAt;
    @Column(name = "driver_input_closed_at")
    private Instant driverInputClosedAt;
    @Column(name = "driver_input_closed_by", length = 255)
    private String driverInputClosedBy;
    @Column(name = "driver_input_close_reason", length = 1200)
    private String driverInputCloseReason;

    @Column(name = "recovery_signing_secret_ciphertext", columnDefinition = "text")
    private String recoverySigningSecretCiphertext;
    @Column(name = "driver_pending_gps_count", nullable = false)
    private int driverPendingGpsCount;
    @Column(name = "driver_pending_media_count", nullable = false)
    private int driverPendingMediaCount;
    @Column(name = "driver_last_local_gps_at")
    private Instant driverLastLocalGpsAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "corrective_parent_session_id")
    private WorkSession correctiveParentSession;
    @Column(name = "created_by_username", nullable = false)
    private String createdByUsername;
    @Column(name = "coverage_recalc_requested_at")
    private Instant coverageRecalcRequestedAt;
    @Column(name = "coverage_recalculated_at")
    private Instant coverageRecalculatedAt;
    @Column(name = "last_gps_received_at")
    private Instant lastGpsReceivedAt;
    @Enumerated(EnumType.STRING)
    @Column(name = "gps_health_status", nullable = false, length = 40)
    private GpsHealthStatus gpsHealthStatus = GpsHealthStatus.UNKNOWN;
    @Column(name = "night_rate_multiplier_bps", nullable = false)
    private int nightRateMultiplierBps = 10000;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tariff_snapshot_id")
    private ContractorRate tariffSnapshot;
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
