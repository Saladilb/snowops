package com.snowops.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.Report;
import com.snowops.model.ReportSnapshotDocument;
import com.snowops.model.EvidenceMedia;
import com.snowops.model.RoadSegment;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportSnapshotServiceTest {
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    @Mock SnowOpsRepository repository;
    private ReportSnapshotService service;
    private UUID settlementId;
    private UUID sessionId;
    private Instant publishedAt;

    @BeforeEach
    void setUp() {
        service = new ReportSnapshotService(objectMapper, repository,
            "test-report-hmac-secret-with-more-than-forty-eight-characters");
        when(repository.save(any(ReportSnapshotDocument.class))).thenAnswer(invocation -> invocation.getArgument(0));
        settlementId = UUID.randomUUID();
        sessionId = UUID.randomUUID();
        publishedAt = Instant.parse("2026-01-12T12:00:00Z");
    }

    @Test
    void writesAndVerifiesSharedSignedSnapshot() {
        Report report = report(sessionId, settlementId, 1);
        PublishedReportSnapshot snapshot = snapshot(sessionId, settlementId);

        service.write(report, snapshot);

        assertThat(report.getSnapshotSha256()).hasSize(64);
        assertThat(report.getReportSnapshot().getSnapshotHmacSha256()).hasSize(64);
        assertThat(report.getSnapshotVersion()).isEqualTo(ReportSnapshotService.CURRENT_VERSION);
        assertThat(service.read(report)).contains(snapshot);
    }

    @Test
    void rejectsTamperedSnapshotJson() {
        Report report = report(sessionId, settlementId, 1);
        service.write(report, snapshot(sessionId, settlementId));
        ReportSnapshotDocument document = report.getReportSnapshot();
        document.setSnapshotJson(document.getSnapshotJson().replace("Лесной", "Подменённый"));

        assertThatThrownBy(() -> service.read(report))
            .isInstanceOf(DomainException.class)
            .hasMessageContaining("Контрольная сумма");
    }

    @Test
    void rejectsSnapshotLinkedToAnotherSession() {
        Report report = report(sessionId, settlementId, 1);
        service.write(report, snapshot(sessionId, settlementId));
        report.setWorkSession(workSession(UUID.randomUUID(), settlementId));

        assertThatThrownBy(() -> service.read(report))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("REPORT_SNAPSHOT_SCOPE_MISMATCH");
    }

    @Test
    void rejectsSnapshotLinkedToAnotherRevision() {
        Report report = report(sessionId, settlementId, 1);
        service.write(report, snapshot(sessionId, settlementId));
        report.setRevision(2);

        assertThatThrownBy(() -> service.read(report))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("REPORT_SNAPSHOT_SCOPE_MISMATCH");
    }

    @Test
    void rejectsJsonWithDifferentSettlementIdentityEvenWhenSignatureIsValid() {
        Report report = report(sessionId, settlementId, 1);
        service.write(report, snapshot(sessionId, UUID.randomUUID()));

        assertThatThrownBy(() -> service.read(report))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("REPORT_SNAPSHOT_SCOPE_MISMATCH");
    }

    @Test
    void rejectsEvidenceLinkedOutsideFrozenRoadScope() {
        RoadSegment road = new RoadSegment();
        road.setId(UUID.randomUUID());
        road.setName("Живая подменённая дорога");
        EvidenceMedia evidence = new EvidenceMedia();
        evidence.setId(UUID.randomUUID());
        evidence.setRoadSegment(road);

        assertThatThrownBy(() -> service.evidenceSnapshots(List.of(evidence), List.of()))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("EVIDENCE_ROAD_OUT_OF_FROZEN_SCOPE");
    }

    private Report report(UUID reportSessionId, UUID reportSettlementId, int revision) {
        Report report = new Report();
        report.setWorkSession(workSession(reportSessionId, reportSettlementId));
        report.setRevision(revision);
        return report;
    }

    private WorkSession workSession(UUID id, UUID owningSettlementId) {
        Settlement settlement = new Settlement();
        settlement.setId(owningSettlementId);
        WorkSession session = new WorkSession();
        session.setId(id);
        session.setSettlement(settlement);
        return session;
    }

    private PublishedReportSnapshot snapshot(UUID snapshotSessionId, UUID snapshotSettlementId) {
        return new PublishedReportSnapshot(
            ReportSnapshotService.CURRENT_VERSION, publishedAt, "admin",
            new PublishedReportSnapshot.SettlementSnapshot(
                snapshotSettlementId, "Лесной", "Адрес", "Регион", "Район", "Europe/Moscow",
                55.0, 49.0, 15, "lesnoy", 100, 180, 1095, 72),
            new PublishedReportSnapshot.SessionSnapshot(
                snapshotSessionId, WorkSessionStatus.PUBLISHED, "Снегопад", null,
                null, null, null, null, null, null, null, null,
                "Водитель", publishedAt.minusSeconds(3600), publishedAt, 0,
                "План", "Комментарий водителя", "Проверено", "Работы завершены", "admin",
                publishedAt.minusSeconds(3700), "Водитель", "v1"),
            null,
            new PublishedReportSnapshot.MetricsSnapshot(80, 60, 10, 8, 1, 0, 10000L),
            List.of(), List.of());
    }
}
