package com.snowops.model;

import com.snowops.common.DomainEnums.ProductMode;
import com.snowops.common.DomainEnums.PublicVisibilityProfile;
import com.snowops.common.DomainEnums.ResidentIssueIntakeMode;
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
@Table(name = "settlements")
@Getter
@Setter
@NoArgsConstructor
public class Settlement extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;
    @Column(nullable = false)
    private String name;
    @Column(name = "address_text", length = 500)
    private String addressText;
    private String region;
    @Column(name = "city_or_district")
    private String cityOrDistrict;
    @Column(nullable = false, length = 64)
    private String timezone;
    @Column(name = "map_center_lat", nullable = false)
    private double mapCenterLat;
    @Column(name = "map_center_lon", nullable = false)
    private double mapCenterLon;
    @Column(name = "map_zoom", nullable = false)
    private int mapZoom;
    @Column(name = "public_slug", nullable = false, unique = true, length = 120)
    private String publicSlug;
    @Column(name = "public_enabled", nullable = false)
    private boolean publicEnabled;
    @Enumerated(EnumType.STRING)
    @Column(name = "product_mode", nullable = false, length = 40)
    private ProductMode productMode = ProductMode.SETTLEMENT;
    @Enumerated(EnumType.STRING)
    @Column(name = "public_visibility_profile", nullable = false, length = 40)
    private PublicVisibilityProfile publicVisibilityProfile = PublicVisibilityProfile.STATUS_ONLY;
    @Column(name = "public_compact_default", nullable = false)
    private boolean publicCompactDefault = true;
    @Enumerated(EnumType.STRING)
    @Column(name = "resident_issue_intake_mode", nullable = false, length = 40)
    private ResidentIssueIntakeMode residentIssueIntakeMode = ResidentIssueIntakeMode.PUBLISHED_ONLY;
    @Column(name = "resident_issue_photo_enabled", nullable = false)
    private boolean residentIssuePhotoEnabled = true;
    @Column(name = "homes_count")
    private Integer homesCount;
    @Column(name = "gps_retention_days", nullable = false)
    private int gpsRetentionDays = 180;
    @Column(name = "report_retention_days", nullable = false)
    private int reportRetentionDays = 1095;
    @Column(name = "evidence_retention_hours", nullable = false)
    private int evidenceRetentionHours = 72;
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
