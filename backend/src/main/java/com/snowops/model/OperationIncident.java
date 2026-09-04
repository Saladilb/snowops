package com.snowops.model;

import com.snowops.common.DomainEnums.IncidentStatus;
import com.snowops.common.DomainEnums.IncidentType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.locationtech.jts.geom.Point;

import java.time.Instant;

@Entity
@Table(name = "operation_incidents")
@Getter @Setter @NoArgsConstructor
public class OperationIncident extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "operation_id", nullable = false) private WorkOperation operation;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "work_session_id") private WorkSession workSession;
    @Enumerated(EnumType.STRING) @Column(name = "incident_type", nullable = false, length = 40) private IncidentType incidentType;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40) private IncidentStatus status = IncidentStatus.OPEN;
    @Column(nullable = false, length = 2000) private String description;
    @Column(columnDefinition = "geometry(Point,4326)") private Point position;
    @Column(name = "occurred_at", nullable = false) private Instant occurredAt;
    @Column(name = "resolved_at") private Instant resolvedAt;
    @Column(length = 2000) private String resolution;
    @Column(name = "created_by", nullable = false) private String createdBy;
    @Version @Column(nullable = false) private long version;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;
}
