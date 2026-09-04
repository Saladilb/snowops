package com.snowops.service;

import com.snowops.common.DomainEnums.ReportStatus;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.OperationsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.Report;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PublicViewServiceTest {
    @Mock SnowOpsRepository repository;
    @Mock OperationsRepository operationsRepository;
    @Mock TrackingRepository trackingRepository;
    @Mock WorkResultRepository resultRepository;
    @Mock ApiMapper mapper;
    @Mock CoverageService coverageService;
    @Mock ReportSnapshotService snapshotService;
    @Mock SeasonAggregateService seasonAggregates;
    @Mock PublicSeasonProjectionService seasonProjection;
    @Mock ResidentIssueService residentIssueService;
    @Mock PublicVisibilityService publicVisibilityService;
    @Mock PublicRoadPresentationService publicRoadPresentationService;
    @Mock PublicReportAccessPolicy publicReportAccessPolicy;

    private PublicViewService service;

    @BeforeEach
    void setUp() {
        service = new PublicViewService(repository, operationsRepository, trackingRepository, resultRepository, mapper,
            coverageService, snapshotService, seasonAggregates, seasonProjection, residentIssueService,
            publicVisibilityService, publicRoadPresentationService, publicReportAccessPolicy);
    }

    @Test
    void publishedPageNeverFallsBackToMutableRowsWithoutSharedSignedSnapshot() {
        UUID settlementId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setId(settlementId);
        settlement.setName("Лесной");
        settlement.setPublicSlug("lesnoy");
        settlement.setPublicEnabled(true);
        settlement.setReportRetentionDays(30);
        WorkSession session = new WorkSession();
        session.setId(sessionId);
        session.setSettlement(settlement);
        session.setStatus(WorkSessionStatus.PUBLISHED);
        Report report = new Report();
        report.setStatus(ReportStatus.PUBLISHED);
        report.setPublishedAt(Instant.now());

        when(repository.settlementBySlug("lesnoy")).thenReturn(Optional.of(settlement));
        when(repository.latestPublicVisibleWorkSession(eq(settlementId), any(Instant.class)))
            .thenReturn(Optional.of(session));
        when(resultRepository.report(sessionId, ReportType.PUBLIC)).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> service.settlement("lesnoy"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("PUBLISHED_REPORT_SNAPSHOT_UNAVAILABLE");
    }
}
