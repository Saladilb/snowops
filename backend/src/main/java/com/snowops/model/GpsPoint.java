package com.snowops.model;

import com.snowops.common.DomainEnums.GpsPointSource;
import com.snowops.common.DomainEnums.GpsQualityStatus;
import com.snowops.common.DomainEnums.TelemetryTrustLevel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.locationtech.jts.geom.Point;

import java.time.Instant;

@Entity
@Table(name = "gps_points")
@Getter
@Setter
@NoArgsConstructor
public class GpsPoint extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_session_id", nullable = false)
    private WorkSession workSession;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vehicle_id")
    private Vehicle vehicle;
    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;
    @Column(nullable = false, columnDefinition = "geometry(Point,4326)")
    private Point position;
    @Column(name = "accuracy_m")
    private Double accuracyM;
    @Column(name = "speed_mps")
    private Double speedMps;
    @Column(name = "heading_deg")
    private Double headingDeg;
    @Column(name = "battery_level")
    private Double batteryLevel;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private GpsPointSource source;
    @Enumerated(EnumType.STRING)
    @Column(name = "quality_status", nullable = false, length = 40)
    private GpsQualityStatus qualityStatus = GpsQualityStatus.ACCEPTED;
    @Column(name = "quality_reason", length = 1000)
    private String qualityReason;
    @Column(name = "claimed_source", length = 40)
    private String claimedSource;
    @Column(name = "server_received_at", nullable = false)
    private Instant serverReceivedAt;
    @Column(name = "derived_speed_mps")
    private Double derivedSpeedMps;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_road_segment_id")
    private RoadSegment assignedRoadSegment;
    @Column(name = "assignment_distance_m")
    private Double assignmentDistanceM;
    @Column(name = "assignment_ambiguous", nullable = false)
    private boolean assignmentAmbiguous;
    @Column(name = "device_id", length = 255)
    private String deviceId;
    @Column(name = "signature_valid")
    private Boolean signatureValid;
    @Column(name = "sequence_number")
    private Long sequenceNumber;
    @Enumerated(EnumType.STRING)
    @Column(name = "trust_level", nullable = false, length = 40)
    private TelemetryTrustLevel trustLevel = TelemetryTrustLevel.BROWSER_WEAK;
    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
