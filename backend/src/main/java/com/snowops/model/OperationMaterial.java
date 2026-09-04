package com.snowops.model;

import com.snowops.common.DomainEnums.MaterialType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "operation_materials")
@Getter @Setter @NoArgsConstructor
public class OperationMaterial extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "operation_id", nullable = false) private WorkOperation operation;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "work_session_id") private WorkSession workSession;
    @Enumerated(EnumType.STRING) @Column(name = "material_type", nullable = false, length = 40) private MaterialType materialType;
    @Column(nullable = false, precision = 18, scale = 3) private BigDecimal quantity;
    @Column(nullable = false, length = 40) private String unit;
    @Column(name = "unit_price_kopecks") private Long unitPriceKopecks;
    @Column(name = "total_amount_kopecks") private Long totalAmountKopecks;
    @Column(length = 1000) private String comment;
    @Column(name = "created_by", nullable = false) private String createdBy;
    @Version @Column(nullable = false) private long version;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;
}
