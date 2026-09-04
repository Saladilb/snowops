package com.snowops.model;

import com.snowops.common.DomainEnums.CoverageStatus;
import com.snowops.common.DomainEnums.CoverageMethod;
import com.snowops.common.DomainEnums.CoverageDecisionSource;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "segment_coverages", uniqueConstraints = @UniqueConstraint(columnNames = {"work_session_id", "road_segment_id"}))
@Getter
@Setter
@NoArgsConstructor
public class SegmentCoverage extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_session_id", nullable = false)
    private WorkSession workSession;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "road_segment_id", nullable = false)
    private RoadSegment roadSegment;
    @Enumerated(EnumType.STRING)
    @Column(name = "coverage_status", nullable = false, length = 40)
    private CoverageStatus coverageStatus;
    @Column(name = "coverage_percent", nullable = false)
    private double coveragePercent;
    @Column(name = "first_seen_at")
    private Instant firstSeenAt;
    @Column(name = "last_seen_at")
    private Instant lastSeenAt;
    @Column(name = "gps_points_count", nullable = false)
    private int gpsPointsCount;
    @Column(name = "evidence_score", nullable = false)
    private double evidenceScore;
    @Column(length = 2000)
    private String notes;
    @Column(name = "manual_override", nullable = false)
    private boolean manualOverride;
    @Enumerated(EnumType.STRING)
    @Column(name = "coverage_method", nullable = false, length = 40)
    private CoverageMethod coverageMethod = CoverageMethod.GPS_PROXIMITY;
    @Column(name = "confidence_reason", length = 1000)
    private String confidenceReason;
    @Column(name = "matched_distance_meters", nullable = false)
    private double matchedDistanceMeters;
    @Column(name = "matched_duration_seconds", nullable = false)
    private long matchedDurationSeconds;
    @Column(name = "low_accuracy_points_count", nullable = false)
    private int lowAccuracyPointsCount;
    @Column(name = "gps_gap_count", nullable = false)
    private int gpsGapCount;
    @Column(name = "road_name_snapshot", nullable = false)
    private String roadNameSnapshot;
    @Column(name = "priority_snapshot", nullable = false, length = 40)
    private String prioritySnapshot;
    @Enumerated(EnumType.STRING)
    @Column(name = "automatic_status", nullable = false, length = 40)
    private CoverageStatus automaticStatus;
    @Column(name = "automatic_coverage_percent", nullable = false)
    private double automaticCoveragePercent;
    @Column(name = "automatic_evidence_score", nullable = false)
    private double automaticEvidenceScore;
    @Enumerated(EnumType.STRING)
    @Column(name = "final_status", nullable = false, length = 40)
    private CoverageStatus finalStatus;
    @Enumerated(EnumType.STRING)
    @Column(name = "decision_source", nullable = false, length = 40)
    private CoverageDecisionSource decisionSource = CoverageDecisionSource.AUTOMATIC;
    @Column(name = "override_reason", length = 1000)
    private String overrideReason;
    @Column(name = "override_by")
    private String overrideBy;
    @Column(name = "override_at")
    private Instant overrideAt;
    @Column(name = "pass_count", nullable = false)
    private int passCount;
    @Column(name = "longest_continuous_pass_meters", nullable = false)
    private double longestContinuousPassMeters;
    @Column(name = "ambiguous_points_count", nullable = false)
    private int ambiguousPointsCount;
    @Column(name = "suspicious_points_count", nullable = false)
    private int suspiciousPointsCount;
    @Column(name = "trusted_points_count", nullable = false)
    private int trustedPointsCount;
    @Column(name = "weak_points_count", nullable = false)
    private int weakPointsCount;
    @Version
    @Column(nullable = false)
    private long version;
    @Column(name = "calculated_at", nullable = false)
    private Instant calculatedAt;
}
