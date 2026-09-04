package com.snowops.model;

import com.snowops.common.DomainEnums.ResidentIssueStatus;
import com.snowops.common.DomainEnums.ResidentIssueType;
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
@Table(name = "resident_issues")
@Getter
@Setter
@NoArgsConstructor
public class ResidentIssue extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", nullable = false)
    private Settlement settlement;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "road_segment_id")
    private RoadSegment roadSegment;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "linked_work_session_id")
    private WorkSession linkedWorkSession;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "repeat_session_id")
    private WorkSession repeatSession;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "photo_storage_object_id")
    private MediaStorageObject photoStorageObject;

    @Column(name = "public_code", nullable = false, unique = true, length = 20)
    private String publicCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "issue_type", nullable = false, length = 40)
    private ResidentIssueType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private ResidentIssueStatus status = ResidentIssueStatus.NEW;

    @Column(nullable = false, length = 1200)
    private String description;

    @Column(name = "public_description", length = 1200)
    private String publicDescription;

    @Column(name = "public_photo_visible", nullable = false)
    private boolean publicPhotoVisible;

    @Column(name = "publication_review_required", nullable = false)
    private boolean publicationReviewRequired;

    @Column(name = "resolution_comment", length = 1200)
    private String resolutionComment;

    @Column(name = "public_resolution_comment", length = 1200)
    private String publicResolutionComment;

    @Column(name = "support_count", nullable = false)
    private int supportCount = 1;

    @Column(name = "photo_mime_type", length = 100)
    private String photoMimeType;

    @Column(name = "photo_size_bytes")
    private Long photoSizeBytes;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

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
