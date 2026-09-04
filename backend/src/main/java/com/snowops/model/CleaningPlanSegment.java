package com.snowops.model;

import com.snowops.common.DomainEnums.TargetLevel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "cleaning_plan_segments", uniqueConstraints = @UniqueConstraint(columnNames = {"plan_id", "road_segment_id"}))
@Getter
@Setter
@NoArgsConstructor
public class CleaningPlanSegment extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false)
    private CleaningPlan plan;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "road_segment_id", nullable = false)
    private RoadSegment roadSegment;
    @Column(name = "order_index")
    private Integer orderIndex;
    @Column(nullable = false)
    private boolean required;
    @Enumerated(EnumType.STRING)
    @Column(name = "target_level", nullable = false, length = 40)
    private TargetLevel targetLevel;
    @Column(length = 1000)
    private String notes;
    @Version
    @Column(nullable = false)
    private long version;
}
