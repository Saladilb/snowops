package com.snowops.model;

import com.snowops.common.DomainEnums.RoadPriority;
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
import org.locationtech.jts.geom.LineString;

import java.time.Instant;

@Entity
@Table(name = "road_segments")
@Getter
@Setter
@NoArgsConstructor
public class RoadSegment extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", nullable = false)
    private Settlement settlement;
    @Column(nullable = false)
    private String name;
    @Column(nullable = false, columnDefinition = "geometry(LineString,4326)")
    private LineString geometry;
    @Column(name = "length_meters", nullable = false)
    private double lengthMeters;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private RoadPriority priority;
    @Column(name = "winter_active", nullable = false)
    private boolean winterActive;
    @Column(length = 1000)
    private String notes;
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
