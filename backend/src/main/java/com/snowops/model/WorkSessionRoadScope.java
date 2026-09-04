package com.snowops.model;

import com.snowops.common.DomainEnums.RoadPriority;
import com.snowops.common.DomainEnums.TargetLevel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.locationtech.jts.geom.LineString;

import java.time.Instant;

@Entity
@Table(name = "work_session_road_scope")
@Getter @Setter @NoArgsConstructor
public class WorkSessionRoadScope extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_session_id", nullable = false)
    private WorkSession workSession;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "road_segment_id", nullable = false)
    private RoadSegment roadSegment;

    @Column(name = "road_name_snapshot", nullable = false) private String roadNameSnapshot;
    @Column(name = "geometry_snapshot", nullable = false, columnDefinition = "geometry(LineString,4326)") private LineString geometrySnapshot;
    @Column(name = "length_snapshot", nullable = false) private double lengthSnapshot;
    @Enumerated(EnumType.STRING) @Column(name = "priority_snapshot", nullable = false, length = 40) private RoadPriority prioritySnapshot;
    @Column(name = "winter_active_snapshot", nullable = false) private boolean winterActiveSnapshot;
    @Column(name = "plan_order") private Integer planOrder;
    @Column(name = "plan_required_snapshot") private Boolean planRequiredSnapshot;
    @Column(name = "plan_notes_snapshot", length = 2000) private String planNotesSnapshot;
    @Enumerated(EnumType.STRING) @Column(name = "target_level", length = 40) private TargetLevel targetLevel;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
}
