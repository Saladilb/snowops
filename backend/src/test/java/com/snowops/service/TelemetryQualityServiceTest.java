package com.snowops.service;

import com.snowops.data.TrackingRecords;

import com.snowops.common.DomainEnums.GpsPointSource;
import com.snowops.common.DomainEnums.GpsQualityStatus;
import com.snowops.common.DomainEnums.TelemetryTrustLevel;
import com.snowops.data.TrackingRepository;
import com.snowops.data.TrackingRecords.PreviousPoint;
import com.snowops.data.TrackingRecords.RoadMatch;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.GpsPointInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TelemetryQualityServiceTest {
    @Mock TrackingRepository repository;
    @Mock TelemetrySignatureService signatures;
    private TelemetryQualityService service;
    private WorkSession session;

    @BeforeEach
    void setUp() {
        service = new TelemetryQualityService(repository, signatures, 150, 300, 16.7, 35, 80, 8);
        session = new WorkSession();
        session.setId(UUID.randomUUID());
        when(signatures.verify(any(), any())).thenReturn(null);
    }


    @Test
    void rejectsUnsafeThresholdOrderingAtStartup() {
        assertThatThrownBy(() -> new TelemetryQualityService(repository, signatures,
            300, 150, 35, 16.7, 8, 80))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsTeleportDerivedFromPreviousPoint() {
        Instant now = Instant.parse("2026-01-01T00:00:10Z");
        when(repository.latestAcceptedPoint(session.getId(), now)).thenReturn(Optional.of(
            new PreviousPoint(now.minusSeconds(1), 55.0, 49.0, 2.0, UUID.randomUUID())));

        var decision = service.evaluate(session, point(now, 56.0, 50.0, 5.0, 2.0, GpsPointSource.BROWSER),
            now, GpsPointSource.BROWSER, null);

        assertThat(decision.status()).isEqualTo(GpsQualityStatus.REJECTED);
        assertThat(decision.reason()).isEqualTo("GPS_TELEPORT_DETECTED");
    }

    @Test
    void rejectsTeleportToAlreadyStoredForwardPoint() {
        Instant now = Instant.parse("2026-01-01T00:00:10Z");
        when(repository.latestAcceptedPoint(session.getId(), now)).thenReturn(Optional.empty());
        when(repository.nextAcceptedPoint(session.getId(), now)).thenReturn(Optional.of(
            new PreviousPoint(now.plusSeconds(1), 56.0, 50.0, 2.0, UUID.randomUUID())));

        var decision = service.evaluate(session, point(now, 55.0, 49.0, 5.0, 2.0, GpsPointSource.BROWSER),
            now, GpsPointSource.BROWSER, null);

        assertThat(decision.status()).isEqualTo(GpsQualityStatus.REJECTED);
        assertThat(decision.reason()).isEqualTo("GPS_FORWARD_TELEPORT_DETECTED");
    }

    @Test
    void marksParallelRoadAmbiguitySuspicious() {
        Instant now = Instant.parse("2026-01-01T00:00:10Z");
        UUID roadA = UUID.randomUUID(), roadB = UUID.randomUUID();
        when(repository.latestAcceptedPoint(session.getId(), now)).thenReturn(Optional.empty());
        when(repository.closestScopeRoads(session.getId(), 55.0, 49.0, 80))
            .thenReturn(List.of(new RoadMatch(roadA, 6, "A"), new RoadMatch(roadB, 10, "B")));

        var decision = service.evaluate(session, point(now, 55.0, 49.0, 5.0, 2.0, GpsPointSource.BROWSER),
            now, GpsPointSource.BROWSER, null);

        assertThat(decision.status()).isEqualTo(GpsQualityStatus.SUSPICIOUS);
        assertThat(decision.reason()).contains("PARALLEL_ROAD_AMBIGUITY");
        assertThat(decision.ambiguous()).isTrue();
    }

    @Test
    void keepsPreviousRoadWhenDistanceDifferenceIsSmall() {
        Instant now = Instant.parse("2026-01-01T00:00:10Z");
        UUID roadA = UUID.randomUUID(), roadB = UUID.randomUUID();
        when(repository.latestAcceptedPoint(session.getId(), now)).thenReturn(Optional.of(
            new PreviousPoint(now.minusSeconds(10), 55.0, 49.0, 2.0, roadB)));
        when(repository.closestScopeRoads(session.getId(), 55.00001, 49.00001, 80))
            .thenReturn(List.of(new RoadMatch(roadA, 5, "A"), new RoadMatch(roadB, 8, "B")));

        var decision = service.evaluate(session,
            point(now, 55.00001, 49.00001, 5.0, 2.0, GpsPointSource.DEVICE),
            now, GpsPointSource.BROWSER, null);

        assertThat(decision.assignedRoadId()).isEqualTo(roadB);
        assertThat(decision.ambiguous()).isFalse();
        assertThat(decision.reason()).contains("ROAD_CONTINUITY_HYSTERESIS").contains("CLIENT_SOURCE_IGNORED");
    }


    @Test
    void rejectsSignedDeviceReplayAfterQualityChecks() {
        Instant now = Instant.parse("2026-01-01T00:00:10Z");
        UUID road = UUID.randomUUID();
        when(signatures.verify(eq(GpsPointSource.DEVICE), any())).thenReturn(true);
        when(repository.latestAcceptedPoint(session.getId(), now)).thenReturn(Optional.empty());
        when(repository.closestScopeRoads(session.getId(), 55.0, 49.0, 80))
            .thenReturn(List.of(new RoadMatch(road, 5, "A")));
        when(repository.acceptDeviceSequence(session.getId(), "gps-unit-1", 42L)).thenReturn(false);

        var decision = service.evaluate(session,
            new GpsPointInput(now, 55.0, 49.0, 5.0, 2.0, null, null, GpsPointSource.DEVICE,
                "gps-unit-1", 42L, "signature"),
            now, GpsPointSource.DEVICE, null);

        assertThat(decision.status()).isEqualTo(GpsQualityStatus.REJECTED);
        assertThat(decision.reason()).isEqualTo("TELEMETRY_SEQUENCE_REPLAY");
        assertThat(decision.trustLevel()).isEqualTo(TelemetryTrustLevel.HARDWARE_SIGNED);
    }

    @Test
    void invalidSignedPointDoesNotConsumeDeviceSequence() {
        Instant now = Instant.parse("2026-01-01T00:00:10Z");
        when(signatures.verify(eq(GpsPointSource.DEVICE), any())).thenReturn(true);

        var decision = service.evaluate(session,
            new GpsPointInput(now, 55.0, 49.0, 999.0, 2.0, null, null, GpsPointSource.DEVICE,
                "gps-unit-1", 43L, "signature"),
            now, GpsPointSource.DEVICE, null);

        assertThat(decision.status()).isEqualTo(GpsQualityStatus.REJECTED);
        assertThat(decision.reason()).isEqualTo("GPS_ACCURACY_UNUSABLE");
        verify(repository, never()).acceptDeviceSequence(any(), any(), anyLong());
    }

    private GpsPointInput point(Instant at, double lat, double lon, Double accuracy, Double speed,
                                GpsPointSource claimedSource) {
        return new GpsPointInput(at, lat, lon, accuracy, speed, null, null, claimedSource,
            "browser", 1L, null);
    }
}
