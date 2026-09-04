package com.snowops.model;

import com.snowops.common.DomainEnums.ReportStatus;
import com.snowops.common.DomainEnums.ReportType;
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

import java.time.Instant;

@Entity
@Table(name = "reports")
@Getter
@Setter
@NoArgsConstructor
public class Report extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_session_id", nullable = false)
    private WorkSession workSession;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private ReportType type;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private ReportStatus status;
    @Column(nullable = false, length = 500)
    private String title;
    @Column(nullable = false, columnDefinition = "text")
    private String summary;
    @Column(name = "public_url", length = 500)
    private String publicUrl;
    @Column(name = "generated_at", nullable = false)
    private Instant generatedAt;
    @Column(name = "published_at")
    private Instant publishedAt;
    @Column(name = "snapshot_json", columnDefinition = "text")
    private String snapshotJson;
    @Column(name = "snapshot_sha256", length = 64)
    private String snapshotSha256;
    @Column(name = "snapshot_version")
    private Integer snapshotVersion;
    @Column(name = "published_by", length = 120)
    private String publishedBy;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "report_snapshot_id")
    private ReportSnapshotDocument reportSnapshot;
    @Column(nullable = false)
    private int revision = 1;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supersedes_report_id")
    private Report supersedesReport;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "replaced_by_report_id")
    private Report replacedByReport;
    @Column(name = "correction_reason", length = 2000)
    private String correctionReason;
    @Column(name = "revoked_at")
    private Instant revokedAt;
    @Column(name = "revoked_by")
    private String revokedBy;
    @Column(name = "archived_at")
    private Instant archivedAt;
    @Column(name = "archive_reason", length = 1000)
    private String archiveReason;
    @Version
    @Column(nullable = false)
    private long version;
}
