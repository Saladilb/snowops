package com.snowops.service;

import com.snowops.common.DomainEnums.EvidenceStatus;
import com.snowops.common.DomainEnums.ReportStatus;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.data.RetentionRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.EvidenceMedia;
import com.snowops.model.Report;
import com.snowops.model.ReportSnapshotDocument;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EvidencePublicRetentionTest {
    @Mock SnowOpsRepository repository;
    @Mock RetentionRepository retentionRepository;
    @Mock TrackingRepository trackingRepository;
    @Mock WorkResultRepository results;
    @Mock ApiMapper mapper;
    @Mock MediaStorageService storage;
    @Mock AuditService audit;
    @Mock MediaStorageFinalizer finalizer;
    @Mock ReportSnapshotService reportSnapshots;
    @Mock DriverInputPolicyService driverInputPolicy;

    @Test
    void directPublicMediaUrlStopsWorkingWhenPublicReportLeavesRetentionWindow() {
        UUID evidenceId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setPublicEnabled(true);
        settlement.setReportRetentionDays(30);
        WorkSession session = new WorkSession();
        session.setId(UUID.randomUUID());
        session.setSettlement(settlement);
        session.setStatus(WorkSessionStatus.PUBLISHED);
        EvidenceMedia evidence = new EvidenceMedia();
        evidence.setWorkSession(session);
        evidence.setStatus(EvidenceStatus.APPROVED);
        evidence.setPublicVisible(true);
        evidence.setExpiresAt(Instant.now().plus(1, ChronoUnit.DAYS));
        Report publicReport = new Report();
        publicReport.setStatus(ReportStatus.PUBLISHED);
        publicReport.setPublishedAt(Instant.now().minus(31, ChronoUnit.DAYS));
        when(repository.require(EvidenceMedia.class, evidenceId)).thenReturn(evidence);
        when(results.report(session.getId(), ReportType.PUBLIC)).thenReturn(Optional.of(publicReport));
        EvidenceService service = new EvidenceService(repository, retentionRepository, trackingRepository, results,
            mapper, storage, audit, finalizer, reportSnapshots, driverInputPolicy, 72, 25_000_000, 50, true);

        assertThatThrownBy(() -> service.publicContent(evidenceId))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("PUBLISHED_EVIDENCE_NOT_FOUND");
        verifyNoInteractions(storage);
    }

    @Test
    void versionSixSnapshotFailsClosedWhenEvidenceWasNotPublished() {
        UUID evidenceId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setPublicEnabled(true);
        settlement.setReportRetentionDays(30);
        WorkSession session = new WorkSession();
        session.setId(UUID.randomUUID());
        session.setSettlement(settlement);
        session.setStatus(WorkSessionStatus.PUBLISHED);
        EvidenceMedia evidence = new EvidenceMedia();
        evidence.setId(evidenceId);
        evidence.setWorkSession(session);
        evidence.setStatus(EvidenceStatus.APPROVED);
        evidence.setPublicVisible(true);
        evidence.setCapturedAt(Instant.parse("2026-01-10T10:00:00Z"));
        evidence.setMimeType("image/jpeg");
        evidence.setSizeBytes(42);
        evidence.setSha256("a".repeat(64));
        evidence.setExpiresAt(Instant.now().plus(1, ChronoUnit.DAYS));
        Report publicReport = new Report();
        publicReport.setStatus(ReportStatus.PUBLISHED);
        publicReport.setPublishedAt(Instant.now().minus(1, ChronoUnit.DAYS));
        publicReport.setReportSnapshot(new ReportSnapshotDocument());
        when(repository.require(EvidenceMedia.class, evidenceId)).thenReturn(evidence);
        when(results.report(session.getId(), ReportType.PUBLIC)).thenReturn(Optional.of(publicReport));
        when(reportSnapshots.read(publicReport)).thenReturn(Optional.of(new PublishedReportSnapshot(
            6, Instant.now(), "admin", null, null, null, null, List.of(), List.of())));
        EvidenceService service = new EvidenceService(repository, retentionRepository, trackingRepository, results,
            mapper, storage, audit, finalizer, reportSnapshots, driverInputPolicy, 72, 25_000_000, 50, true);

        assertThatThrownBy(() -> service.publicContent(evidenceId))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("PUBLISHED_EVIDENCE_NOT_FOUND");
        verifyNoInteractions(storage);
    }
    @Test
    void legacySignedSnapshotCannotExposeEvidenceThatWasNeverInItsManifest() {
        UUID evidenceId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setPublicEnabled(true);
        settlement.setReportRetentionDays(30);
        WorkSession session = new WorkSession();
        session.setId(UUID.randomUUID());
        session.setSettlement(settlement);
        session.setStatus(WorkSessionStatus.PUBLISHED);
        EvidenceMedia evidence = new EvidenceMedia();
        evidence.setId(evidenceId);
        evidence.setWorkSession(session);
        evidence.setStatus(EvidenceStatus.APPROVED);
        evidence.setPublicVisible(true);
        evidence.setCapturedAt(Instant.parse("2026-01-10T10:00:00Z"));
        evidence.setMimeType("image/jpeg");
        evidence.setSizeBytes(42);
        evidence.setSha256("a".repeat(64));
        evidence.setExpiresAt(Instant.now().plus(1, ChronoUnit.DAYS));
        Report publicReport = new Report();
        publicReport.setStatus(ReportStatus.PUBLISHED);
        publicReport.setPublishedAt(Instant.now().minus(1, ChronoUnit.DAYS));
        publicReport.setReportSnapshot(new ReportSnapshotDocument());
        when(repository.require(EvidenceMedia.class, evidenceId)).thenReturn(evidence);
        when(results.report(session.getId(), ReportType.PUBLIC)).thenReturn(Optional.of(publicReport));
        when(reportSnapshots.read(publicReport)).thenReturn(Optional.of(new PublishedReportSnapshot(
            5, Instant.now(), "admin", null, null, null, null, List.of(), null)));
        EvidenceService service = new EvidenceService(repository, retentionRepository, trackingRepository, results,
            mapper, storage, audit, finalizer, reportSnapshots, driverInputPolicy, 72, 25_000_000, 50, true);

        assertThatThrownBy(() -> service.publicContent(evidenceId))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("PUBLISHED_EVIDENCE_NOT_FOUND");
        verifyNoInteractions(storage);
    }

}
