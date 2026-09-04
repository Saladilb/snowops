package com.snowops.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.CoverageDecisionSource;
import com.snowops.common.DomainEnums.CoverageMethod;
import com.snowops.common.DomainEnums.CoverageStatus;
import com.snowops.common.DomainEnums.EvidenceCaptureSource;
import com.snowops.common.DomainEnums.EvidenceMediaType;
import com.snowops.common.DomainEnums.RoadPriority;
import com.snowops.common.DomainEnums.TargetLevel;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.GeoSupport;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.CleaningPlan;
import com.snowops.model.CostCalculation;
import com.snowops.model.EvidenceMedia;
import com.snowops.model.RoadSegment;
import com.snowops.model.SegmentCoverage;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import com.snowops.model.WorkSessionRoadScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ReportSnapshotCaptureTest {
    private final ReportSnapshotService service = new ReportSnapshotService(
        new ObjectMapper().registerModule(new JavaTimeModule()),
        org.mockito.Mockito.mock(SnowOpsRepository.class),
        "test-report-hmac-secret-with-more-than-forty-eight-characters");

    @Test
    void capturesFrozenRoadScopeInsteadOfMutableRoadCatalog() {
        Settlement settlement = settlement();
        CleaningPlan plan = new CleaningPlan();
        plan.setId(UUID.randomUUID());
        plan.setName("Основной план");
        plan.setDescription("Сначала въезд");

        RoadSegment liveRoad = new RoadSegment();
        liveRoad.setId(UUID.randomUUID());
        liveRoad.setSettlement(settlement);
        liveRoad.setName("Название уже изменено после создания выезда");
        liveRoad.setPriority(RoadPriority.SECONDARY);
        liveRoad.setWinterActive(false);
        liveRoad.setGeometry(GeoSupport.lineString(List.of(
            new GeoSupport.LatLon(56.0, 50.0), new GeoSupport.LatLon(56.001, 50.001))));
        liveRoad.setLengthMeters(999);

        WorkSession session = session(settlement, plan);
        WorkSessionRoadScope scope = new WorkSessionRoadScope();
        scope.setWorkSession(session);
        scope.setRoadSegment(liveRoad);
        scope.setRoadNameSnapshot("Главная улица");
        scope.setPrioritySnapshot(RoadPriority.MAIN);
        scope.setWinterActiveSnapshot(true);
        scope.setGeometrySnapshot(GeoSupport.lineString(List.of(
            new GeoSupport.LatLon(55.0, 49.0), new GeoSupport.LatLon(55.001, 49.001))));
        scope.setLengthSnapshot(150);
        scope.setPlanOrder(1);
        scope.setPlanRequiredSnapshot(true);
        scope.setTargetLevel(TargetLevel.MUST_CLEAN);
        scope.setPlanNotesSnapshot("Обязательный участок");

        SegmentCoverage coverage = coverage(session, liveRoad);
        CostCalculation cost = cost();
        EvidenceMedia evidence = new EvidenceMedia();
        evidence.setId(UUID.randomUUID());
        evidence.setWorkSession(session);
        evidence.setRoadSegment(liveRoad);
        evidence.setMediaType(EvidenceMediaType.PHOTO);
        evidence.setCaptureSource(EvidenceCaptureSource.PHONE_WEB);
        evidence.setCapturedAt(Instant.parse("2026-01-12T09:00:00Z"));
        evidence.setMimeType("image/jpeg");
        evidence.setSizeBytes(1234);
        evidence.setSha256("a".repeat(64));
        evidence.setExpiresAt(Instant.parse("2026-01-15T09:00:00Z"));

        PublishedReportSnapshot snapshot = service.capture(session, List.of(scope), List.of(coverage), cost, List.of(evidence),
            Instant.parse("2026-01-12T11:00:00Z"), "admin");

        assertThat(snapshot.settlement().homesCount()).isEqualTo(100);
        assertThat(snapshot.session().publicComment()).isEqualTo("Основные дороги пройдены");
        assertThat(snapshot.session().cleaningPlanName()).isEqualTo("План на момент создания выезда");
        assertThat(snapshot.session().contractorName()).isEqualTo("Подрядчик на момент создания");
        assertThat(snapshot.session().vehicleName()).isEqualTo("Трактор на момент создания");
        assertThat(snapshot.session().vehiclePlateNumber()).isEqualTo("А001АА");
        assertThat(snapshot.cost().approvedAmountKopecks()).isEqualTo(850_000L);
        assertThat(snapshot.roads()).singleElement().satisfies(item -> {
            assertThat(item.name()).isEqualTo("Главная улица");
            assertThat(item.lengthMeters()).isEqualTo(150);
            assertThat(item.priority()).isEqualTo(RoadPriority.MAIN);
            assertThat(item.winterActive()).isTrue();
            assertThat(item.coordinates().get(0).lat()).isEqualTo(55.0);
            assertThat(item.planOrderIndex()).isEqualTo(1);
            assertThat(item.planRequired()).isTrue();
            assertThat(item.planTargetLevel()).isEqualTo(TargetLevel.MUST_CLEAN);
            assertThat(item.planNotes()).isEqualTo("Обязательный участок");
            assertThat(item.automaticStatus()).isEqualTo(CoverageStatus.COVERED);
            assertThat(item.automaticCoveragePercent()).isEqualTo(95);
            assertThat(item.finalStatus()).isEqualTo(CoverageStatus.NOT_COVERED);
            assertThat(item.coveragePercent()).isZero();
            assertThat(item.decisionSource()).isEqualTo(CoverageDecisionSource.MANUAL.name());
            assertThat(item.trustedPointsCount()).isEqualTo(8);
            assertThat(item.weakPointsCount()).isEqualTo(2);
        });
        assertThat(snapshot.evidence()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(evidence.getId());
            assertThat(item.roadSegmentName()).isEqualTo("Главная улица");
            assertThat(item.captureSource()).isEqualTo(EvidenceCaptureSource.PHONE_WEB);
            assertThat(item.sha256()).isEqualTo("a".repeat(64));
        });
    }

    private Settlement settlement() {
        Settlement settlement = new Settlement();
        settlement.setId(UUID.randomUUID());
        settlement.setName("Лесной");
        settlement.setAddressText("Адрес");
        settlement.setRegion("Регион");
        settlement.setCityOrDistrict("Район");
        settlement.setTimezone("Europe/Moscow");
        settlement.setMapCenterLat(55);
        settlement.setMapCenterLon(49);
        settlement.setMapZoom(15);
        settlement.setPublicSlug("lesnoy");
        settlement.setHomesCount(100);
        settlement.setGpsRetentionDays(180);
        settlement.setReportRetentionDays(1095);
        settlement.setEvidenceRetentionHours(72);
        return settlement;
    }

    private WorkSession session(Settlement settlement, CleaningPlan plan) {
        WorkSession session = new WorkSession();
        session.setId(UUID.randomUUID());
        session.setSettlement(settlement);
        session.setCleaningPlan(plan);
        session.setCleaningPlanNameSnapshot("План на момент создания выезда");
        session.setCleaningPlanDescriptionSnapshot("Замороженное описание плана");
        session.setContractorNameSnapshot("Подрядчик на момент создания");
        session.setVehicleNameSnapshot("Трактор на момент создания");
        session.setVehiclePlateSnapshot("А001АА");
        session.setStatus(WorkSessionStatus.PUBLISHED);
        session.setReason("Снегопад");
        session.setDriverName("Иван");
        session.setStartedAt(Instant.parse("2026-01-12T07:00:00Z"));
        session.setEndedAt(Instant.parse("2026-01-12T10:00:00Z"));
        session.setPausedSeconds(600);
        session.setPlannedComment("План");
        session.setDriverComment("Выполнено");
        session.setAdminComment("Проверено");
        session.setPublicComment("Основные дороги пройдены");
        session.setCreatedByUsername("admin");
        return session;
    }

    private SegmentCoverage coverage(WorkSession session, RoadSegment road) {
        SegmentCoverage coverage = new SegmentCoverage();
        coverage.setWorkSession(session);
        coverage.setRoadSegment(road);
        coverage.setAutomaticStatus(CoverageStatus.COVERED);
        coverage.setAutomaticCoveragePercent(95);
        coverage.setAutomaticEvidenceScore(90);
        coverage.setFinalStatus(CoverageStatus.NOT_COVERED);
        coverage.setCoverageStatus(CoverageStatus.NOT_COVERED);
        coverage.setCoveragePercent(95);
        coverage.setEvidenceScore(90);
        coverage.setDecisionSource(CoverageDecisionSource.MANUAL);
        coverage.setManualOverride(true);
        coverage.setOverrideReason("Снегоуборка визуально не подтверждена");
        coverage.setOverrideBy("admin");
        coverage.setOverrideAt(Instant.parse("2026-01-12T10:30:00Z"));
        coverage.setCoverageMethod(CoverageMethod.MANUAL_OVERRIDE);
        coverage.setConfidenceReason("Автоматический проход сохранён отдельно");
        coverage.setMatchedDistanceMeters(145);
        coverage.setMatchedDurationSeconds(180);
        coverage.setTrustedPointsCount(8);
        coverage.setWeakPointsCount(2);
        return coverage;
    }

    private CostCalculation cost() {
        CostCalculation cost = new CostCalculation();
        cost.setTotalMinutes(170);
        cost.setActiveMovementMinutes(130);
        cost.setStoppedMinutes(40);
        cost.setBillableMinutes(180);
        cost.setHourlyRateKopecks(300_000);
        cost.setMinBillableMinutes(120);
        cost.setBillingMode(BillingMode.HOURLY);
        cost.setCalculatedAmountKopecks(900_000);
        cost.setApprovedAmountKopecks(850_000L);
        cost.setApprovalStatus(ApprovalStatus.ADJUSTED);
        cost.setAdjustmentReason("Исключён простой");
        return cost;
    }
}
