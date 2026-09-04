package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.EvidenceStatus;
import com.snowops.common.DomainEnums.ReportStatus;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.data.RetentionRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.EvidenceMedia;
import com.snowops.model.Report;
import com.snowops.model.ReportSnapshotDocument;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.EvidenceModerationRequest;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EvidenceModerationAuditTest {
    @Test
    void recordsActorAndVisibilityTransition() {
        SnowOpsRepository repository = mock(SnowOpsRepository.class);
        WorkResultRepository results = mock(WorkResultRepository.class);
        ReportSnapshotService snapshots = mock(ReportSnapshotService.class);
        AuditService audit = mock(AuditService.class);
        EvidenceMedia evidence = evidence();
        when(repository.require(EvidenceMedia.class, evidence.getId())).thenReturn(evidence);
        when(results.report(evidence.getWorkSession().getId(), ReportType.PUBLIC)).thenReturn(Optional.empty());

        service(repository, results, snapshots, audit).moderate(evidence.getId(),
            new EvidenceModerationRequest(EvidenceStatus.APPROVED, true, "ok"), "chair");

        verify(audit).workSession(eq(evidence.getWorkSession()), eq(AuditEventType.EVIDENCE_MODERATED),
            eq("chair"), eq("ADMIN"), contains("PENDING/false → APPROVED/true"));
    }

    @Test
    void requiresCorrectedSignedReportBeforePublishingPreviouslyExcludedEvidence() {
        SnowOpsRepository repository = mock(SnowOpsRepository.class);
        WorkResultRepository results = mock(WorkResultRepository.class);
        ReportSnapshotService snapshots = mock(ReportSnapshotService.class);
        EvidenceMedia evidence = evidence();
        Report report = new Report();
        report.setStatus(ReportStatus.PUBLISHED);
        report.setType(ReportType.PUBLIC);
        report.setReportSnapshot(new ReportSnapshotDocument());
        when(repository.require(EvidenceMedia.class, evidence.getId())).thenReturn(evidence);
        when(results.report(evidence.getWorkSession().getId(), ReportType.PUBLIC)).thenReturn(Optional.of(report));
        when(snapshots.read(report)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(repository, results, snapshots, mock(AuditService.class)).moderate(
            evidence.getId(), new EvidenceModerationRequest(EvidenceStatus.APPROVED, true, "late approval"), "chair"))
            .isInstanceOf(com.snowops.common.DomainException.class)
            .extracting(error -> ((com.snowops.common.DomainException) error).code())
            .isEqualTo("EVIDENCE_REPORT_CORRECTION_REQUIRED");
    }

    private EvidenceMedia evidence() {
        EvidenceMedia evidence = new EvidenceMedia();
        evidence.setId(UUID.randomUUID());
        evidence.setStatus(EvidenceStatus.PENDING);
        evidence.setPublicVisible(false);
        evidence.setExpiresAt(Instant.now().plusSeconds(3600));
        WorkSession session = new WorkSession();
        session.setId(UUID.randomUUID());
        session.setSettlement(new Settlement());
        evidence.setWorkSession(session);
        return evidence;
    }

    private EvidenceService service(SnowOpsRepository repository, WorkResultRepository results,
                                    ReportSnapshotService snapshots, AuditService audit) {
        return new EvidenceService(repository, mock(RetentionRepository.class),
            mock(TrackingRepository.class), results, mock(ApiMapper.class),
            mock(MediaStorageService.class), audit, mock(MediaStorageFinalizer.class),
            snapshots, mock(DriverInputPolicyService.class), 72, 25_000_000, 50, true);
    }
}
