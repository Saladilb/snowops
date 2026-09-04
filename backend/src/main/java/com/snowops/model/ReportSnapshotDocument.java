package com.snowops.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "report_snapshots")
@Getter @Setter @NoArgsConstructor
public class ReportSnapshotDocument extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "work_session_id", nullable = false) private WorkSession workSession;
    @Column(nullable = false) private int revision;
    @Column(name = "schema_version", nullable = false) private int schemaVersion;
    @Column(name = "snapshot_json", nullable = false, columnDefinition = "text") private String snapshotJson;
    @Column(name = "snapshot_sha256", nullable = false, length = 64) private String snapshotSha256;
    @Column(name = "snapshot_hmac_sha256", nullable = false, length = 64) private String snapshotHmacSha256;
    @Column(name = "generated_at", nullable = false) private Instant generatedAt;
    @Column(name = "published_at", nullable = false) private Instant publishedAt;
    @Column(name = "published_by", nullable = false) private String publishedBy;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "previous_snapshot_id") private ReportSnapshotDocument previousSnapshot;
    @Column(name = "correction_reason", length = 2000) private String correctionReason;
}
