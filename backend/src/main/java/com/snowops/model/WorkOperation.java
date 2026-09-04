package com.snowops.model;

import com.snowops.common.DomainEnums.WorkOperationStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@Entity
@Table(name = "work_operations")
@Getter @Setter @NoArgsConstructor
public class WorkOperation extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", nullable = false)
    private Settlement settlement;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "weather_event_id")
    private WeatherEvent weatherEvent;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "season_budget_id", nullable = false)
    private SeasonBudget seasonBudget;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private WorkOperationStatus status = WorkOperationStatus.PLANNED;

    @Column(nullable = false, length = 1000)
    private String reason;

    @Column(name = "started_at") private Instant startedAt;
    @Column(name = "ended_at") private Instant endedAt;
    @Column(name = "response_sla_minutes") private Integer responseSlaMinutes;
    @Column(name = "planned_budget_kopecks") private Long plannedBudgetKopecks;
    @Column(name = "created_by_username", nullable = false) private String createdByUsername;
    @Version @Column(nullable = false) private long version;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;
}
