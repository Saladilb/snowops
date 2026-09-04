package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.GpsPointSource;
import com.snowops.common.DomainEnums.GpsQualityStatus;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.GpsBatchRequest;
import com.snowops.web.ApiModels.GpsBatchResult;
import com.snowops.web.ApiModels.GpsPointInput;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Comparator;
import java.util.List;

@Service
public class TrackingService {
    private final SnowOpsRepository repository;
    private final TrackingRepository trackingRepository;
    private final CoverageService coverageService;
    private final TelemetryQualityService qualityService;
    private final AuditService auditService;
    private final DriverInputPolicyService driverInputPolicy;
    private final boolean simulatedTestRouteEnabled;

    public TrackingService(SnowOpsRepository repository,
                           TrackingRepository trackingRepository,
                           CoverageService coverageService,
                           TelemetryQualityService qualityService,
                           AuditService auditService,
                           DriverInputPolicyService driverInputPolicy,
                           @Value("${snowops.features.simulated-test-route-enabled:false}") boolean simulatedTestRouteEnabled) {
        this.repository = repository;
        this.trackingRepository = trackingRepository;
        this.coverageService = coverageService;
        this.qualityService = qualityService;
        this.auditService = auditService;
        this.driverInputPolicy = driverInputPolicy;
        this.simulatedTestRouteEnabled = simulatedTestRouteEnabled;
    }

    @Transactional
    public GpsBatchResult appendSession(java.util.UUID sessionId, GpsBatchRequest request, String remoteAddr,
                                        GpsPointSource serverSource) {
        return append(sessionId, request, remoteAddr, serverSource);
    }

    private GpsBatchResult append(java.util.UUID sessionId, GpsBatchRequest request, String remoteAddr,
                                  GpsPointSource serverSource) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        driverInputPolicy.requireInputOpen(session);
        if (session.getDriverConsentAcceptedAt() == null) {
            throw DomainException.conflict("DRIVER_CONSENT_REQUIRED",
                "GPS водителя нельзя принимать без подтверждённого согласия на фиксацию геолокации.");
        }
        String payloadSha256 = GpsBatchDigest.sha256(request.points());
        if (!payloadSha256.equals(request.payloadSha256())) {
            throw DomainException.badRequest("GPS_BATCH_PAYLOAD_HASH_INVALID",
                "Контрольная сумма GPS-пакета не соответствует его содержимому.");
        }
        var claim = trackingRepository.claimBatch(session.getId(), request.points().size(), serverSource.name(),
            request.clientBatchId(), payloadSha256, remoteAddr);
        if (!claim.claimed()) {
            var existing = claim.existing();
            if (existing == null) {
                throw DomainException.conflict("GPS_BATCH_RECEIPT_MISSING",
                    "Не удалось получить подтверждение ранее принятого GPS-пакета.");
            }
            if (!payloadSha256.equals(existing.payloadSha256())) {
                throw DomainException.conflict("GPS_BATCH_ID_PAYLOAD_MISMATCH",
                    "Этот идентификатор GPS-пакета уже использован для другого содержимого.");
            }
            if (existing.completedAt() == null) {
                throw DomainException.conflict("GPS_BATCH_IN_PROGRESS",
                    "GPS-пакет ещё обрабатывается. Повторите отправку с тем же идентификатором.");
            }
            return new GpsBatchResult(existing.total(), existing.accepted(), existing.suspicious(), existing.rejected(),
                false, List.of("DUPLICATE_BATCH"), existing.receiptId(), request.clientBatchId(),
                existing.payloadSha256(), true);
        }
        int accepted = 0, suspicious = 0, rejected = 0, inserted = 0;
        LinkedHashSet<String> reasons = new LinkedHashSet<>();
        List<GpsPointInput> orderedPoints = request.points().stream()
            .sorted(Comparator.comparing(GpsPointInput::recordedAt))
            .toList();
        for (GpsPointInput input : orderedPoints) {
            Instant recordedAt = input.recordedAt();
            String timestampProblem = timestampProblem(session, recordedAt);
            var decision = qualityService.evaluate(session, input, recordedAt, serverSource, timestampProblem);
            int stored = trackingRepository.insertGpsPointV10IfAbsent(
                session.getId(), session.getVehicle() == null ? null : session.getVehicle().getId(), recordedAt,
                input.lat(), input.lon(), input.accuracyM(), input.speedMps(), input.headingDeg(), input.batteryLevel(),
                serverSource.name(), input.source() == null ? null : input.source().name(), decision.status(), decision.reason(),
                decision.derivedSpeedMps(), decision.assignedRoadId(), decision.assignmentDistanceM(), decision.ambiguous(),
                input.deviceId(), decision.signatureValid(), input.sequenceNumber(), decision.trustLevel());
            if (stored == 0) continue;
            inserted++;
            if (decision.reason() != null && !decision.reason().isBlank()) reasons.addAll(List.of(decision.reason().split(",")));
            switch (decision.status()) {
                case ACCEPTED -> accepted++;
                case SUSPICIOUS -> suspicious++;
                case REJECTED -> rejected++;
                default -> { }
            }
        }
        var receipt = trackingRepository.completeBatch(claim.receiptId(), session.getId(), request.points().size(),
            accepted, suspicious, rejected, request.clientBatchId(), payloadSha256, remoteAddr);
        if (accepted + suspicious > 0) trackingRepository.markCoverageDirty(session.getId(), Instant.now());
        if (inserted > 0) {
            auditService.workSession(session,
                suspicious + rejected > 0 ? AuditEventType.GPS_BATCH_FLAGGED : AuditEventType.GPS_BATCH_ACCEPTED,
                "driver-session", "DRIVER", "GPS batch: accepted=" + accepted + ", suspicious=" + suspicious
                    + ", rejected=" + rejected + ", reasons=" + reasons);
        }
        return new GpsBatchResult(request.points().size(), accepted, suspicious, rejected,
            accepted + suspicious > 0, List.copyOf(reasons), receipt.receiptId(), request.clientBatchId(),
            payloadSha256, false);
    }

    @Transactional
    public int simulateTestRouteSession(java.util.UUID sessionId) {
        if (!simulatedTestRouteEnabled) throw DomainException.notFound("TEST_ROUTE_DISABLED", "Кабинетный тестовый маршрут отключён.");
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        if (session.getSessionMode() != com.snowops.common.DomainEnums.WorkSessionMode.TEST || session.getStatus() != WorkSessionStatus.ACTIVE) {
            throw DomainException.conflict("TEST_ROUTE_STATUS_INVALID",
                "Кабинетный маршрут доступен только для активного выезда в режиме TEST.");
        }
        List<Coordinate> positions = new ArrayList<>();
        repository.roadsForSession(session).forEach(road -> {
            LengthIndexedLine indexed = new LengthIndexedLine(road.getGeometry());
            for (int step = 0; step <= 10; step++)
                positions.add(indexed.extractPoint(indexed.getStartIndex()
                    + (indexed.getEndIndex() - indexed.getStartIndex()) * step / 10.0));
        });
        Instant base = Instant.now().minusMillis(Math.max(1000, positions.size() * 50L + 100));
        if (session.getStartedAt() != null && base.isBefore(session.getStartedAt())) base = session.getStartedAt();
        int accepted = 0;
        for (int index = 0; index < positions.size(); index++) {
            Coordinate coordinate = positions.get(index);
            var matches = trackingRepository.closestScopeRoads(session.getId(), coordinate.y, coordinate.x, 80);
            accepted += trackingRepository.insertGpsPointV10IfAbsent(session.getId(),
                session.getVehicle() == null ? null : session.getVehicle().getId(), base.plusMillis(index * 50L),
                coordinate.y, coordinate.x, 7.0, 2.5, null, null, GpsPointSource.BROWSER.name(),
                "SIMULATION", GpsQualityStatus.ACCEPTED, "TEST_ROUTE", 2.5,
                matches.isEmpty() ? null : matches.get(0).roadId(), matches.isEmpty() ? null : matches.get(0).distanceMeters(),
                false, "test-route", null, (long) index, com.snowops.common.DomainEnums.TelemetryTrustLevel.BROWSER_WEAK);
        }
        if (accepted > 0) {
            long generation = trackingRepository.markCoverageDirty(session.getId(), Instant.now());
            coverageService.calculate(session); // deterministic test helper only
            Instant coverageRecalculatedAt = Instant.now();
            trackingRepository.markImmediateCoverageRecalculated(session.getId(), generation, coverageRecalculatedAt);
            session.setCoverageRecalcRequestedAt(null);
            session.setCoverageRecalculatedAt(coverageRecalculatedAt);
        }
        return accepted;
    }

    private String timestampProblem(WorkSession session, Instant recordedAt) {
        Instant now = Instant.now();
        if (recordedAt.isAfter(now.plus(2, ChronoUnit.MINUTES))) return "GPS_TIMESTAMP_IN_FUTURE";
        if (session.getStartedAt() != null && recordedAt.isBefore(session.getStartedAt()))
            return "GPS_TIMESTAMP_BEFORE_SESSION";
        if (session.getEndedAt() != null && recordedAt.isAfter(session.getEndedAt()))
            return "GPS_TIMESTAMP_AFTER_SESSION";
        if (trackingRepository.timestampInsidePause(session.getId(), recordedAt)) return "GPS_POINT_DURING_PAUSE";
        return null;
    }
}
