package com.snowops.model;

import com.snowops.common.DomainEnums.EvidenceCaptureSource;
import com.snowops.common.DomainEnums.EvidenceMediaType;
import com.snowops.common.DomainEnums.EvidenceStatus;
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
import org.locationtech.jts.geom.Point;

import java.time.Instant;

@Entity
@Table(name = "evidence_media")
@Getter
@Setter
@NoArgsConstructor
public class EvidenceMedia extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_session_id", nullable = false)
    private WorkSession workSession;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "road_segment_id")
    private RoadSegment roadSegment;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vehicle_id")
    private Vehicle vehicle;
    @Enumerated(EnumType.STRING)
    @Column(name = "media_type", nullable = false, length = 20)
    private EvidenceMediaType mediaType;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EvidenceStatus status;
    @Enumerated(EnumType.STRING)
    @Column(name = "capture_source", nullable = false, length = 30)
    private EvidenceCaptureSource captureSource;
    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;
    @Column(columnDefinition = "geometry(Point,4326)")
    private Point position;
    @Column(name = "accuracy_m")
    private Double accuracyM;
    @Column(name = "duration_seconds")
    private Integer durationSeconds;
    @Column(name = "mime_type", nullable = false, length = 100)
    private String mimeType;
    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;
    @Column(name = "storage_key", nullable = false, unique = true, length = 1000)
    private String storageKey;
    @Column(nullable = false, length = 64)
    private String sha256;
    @Column(name = "public_visible", nullable = false)
    private boolean publicVisible;
    @Column(name = "moderation_note", length = 1000)
    private String moderationNote;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "storage_object_id")
    private MediaStorageObject storageObject;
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
