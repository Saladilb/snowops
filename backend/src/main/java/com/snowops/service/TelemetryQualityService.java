package com.snowops.service;

import com.snowops.data.TrackingRecords;

import com.snowops.common.DomainEnums.GpsPointSource;
import com.snowops.common.DomainEnums.GpsQualityStatus;
import com.snowops.common.DomainEnums.TelemetryTrustLevel;
import com.snowops.common.DomainException;
import com.snowops.data.TrackingRepository;
import com.snowops.data.TrackingRecords.PreviousPoint;
import com.snowops.data.TrackingRecords.RoadMatch;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.GpsPointInput;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class TelemetryQualityService {
    private final TrackingRepository repository;
    private final TelemetrySignatureService signatureService;
    private final double maxAcceptedAccuracyMeters;
    private final double hardRejectAccuracyMeters;
    private final double maxVehicleSpeedMps;
    private final double teleportSpeedMps;
    private final double roadAssignmentDistanceMeters;
    private final double ambiguityMarginMeters;

    public TelemetryQualityService(TrackingRepository repository,
                                   TelemetrySignatureService signatureService,
                                   @Value("${snowops.tracking.max-accuracy-meters:150}") double maxAcceptedAccuracyMeters,
                                   @Value("${snowops.tracking.hard-reject-accuracy-meters:300}") double hardRejectAccuracyMeters,
                                   @Value("${snowops.tracking.max-vehicle-speed-mps:16.7}") double maxVehicleSpeedMps,
                                   @Value("${snowops.tracking.teleport-speed-mps:35}") double teleportSpeedMps,
                                   @Value("${snowops.tracking.road-assignment-distance-meters:80}") double roadAssignmentDistanceMeters,
                                   @Value("${snowops.tracking.road-ambiguity-margin-meters:8}") double ambiguityMarginMeters) {
        this.repository = repository;
        this.signatureService = signatureService;
        if (!Double.isFinite(maxAcceptedAccuracyMeters) || maxAcceptedAccuracyMeters <= 0
            || !Double.isFinite(hardRejectAccuracyMeters) || hardRejectAccuracyMeters < maxAcceptedAccuracyMeters) {
            throw new IllegalArgumentException(
                "GPS accuracy thresholds must satisfy 0 < accepted <= hard reject");
        }
        if (!Double.isFinite(maxVehicleSpeedMps) || maxVehicleSpeedMps <= 0
            || !Double.isFinite(teleportSpeedMps) || teleportSpeedMps <= maxVehicleSpeedMps) {
            throw new IllegalArgumentException(
                "GPS speed thresholds must satisfy 0 < vehicle speed < teleport speed");
        }
        if (!Double.isFinite(roadAssignmentDistanceMeters) || roadAssignmentDistanceMeters <= 0
            || !Double.isFinite(ambiguityMarginMeters) || ambiguityMarginMeters < 0
            || ambiguityMarginMeters >= roadAssignmentDistanceMeters) {
            throw new IllegalArgumentException(
                "Road matching thresholds must satisfy 0 <= ambiguity margin < assignment distance");
        }
        this.maxAcceptedAccuracyMeters = maxAcceptedAccuracyMeters;
        this.hardRejectAccuracyMeters = hardRejectAccuracyMeters;
        this.maxVehicleSpeedMps = maxVehicleSpeedMps;
        this.teleportSpeedMps = teleportSpeedMps;
        this.roadAssignmentDistanceMeters = roadAssignmentDistanceMeters;
        this.ambiguityMarginMeters = ambiguityMarginMeters;
    }

    public Decision evaluate(WorkSession session, GpsPointInput input, Instant recordedAt,
                             GpsPointSource serverSource, String timestampProblem) {
        List<String> reasons = new ArrayList<>();
        GpsQualityStatus status = GpsQualityStatus.ACCEPTED;
        TelemetryTrustLevel trustLevel = trustLevel(serverSource, null);
        if (timestampProblem != null) return rejected(timestampProblem, null, null, trustLevel);

        Boolean signatureValid = signatureService.verify(serverSource, input);
        trustLevel = trustLevel(serverSource, signatureValid);
        if (Boolean.FALSE.equals(signatureValid)) {
            return rejected("TELEMETRY_SIGNATURE_INVALID", null, signatureValid, trustLevel);
        }
        if (serverSource != GpsPointSource.BROWSER) {
            if (input.deviceId() == null || input.deviceId().isBlank()) {
                return rejected("TELEMETRY_DEVICE_ID_REQUIRED", null, signatureValid, trustLevel);
            }
            if (input.sequenceNumber() == null || input.sequenceNumber() < 0) {
                return rejected("TELEMETRY_SEQUENCE_REQUIRED", null, signatureValid, trustLevel);
            }
        }

        if (input.accuracyM() != null) {
            if (input.accuracyM() > hardRejectAccuracyMeters) return rejected("GPS_ACCURACY_UNUSABLE", null, signatureValid, trustLevel);
            if (input.accuracyM() > maxAcceptedAccuracyMeters) {
                status = GpsQualityStatus.SUSPICIOUS;
                reasons.add("GPS_ACCURACY_LOW");
            }
        }
        if (input.speedMps() != null) {
            if (input.speedMps() > teleportSpeedMps) return rejected("REPORTED_SPEED_IMPOSSIBLE", null, signatureValid, trustLevel);
            if (input.speedMps() > maxVehicleSpeedMps) {
                status = GpsQualityStatus.SUSPICIOUS;
                reasons.add("REPORTED_SPEED_TOO_HIGH");
            }
        }

        Double derivedSpeed = null;
        PreviousPoint previous = repository.latestAcceptedPoint(session.getId(), recordedAt).orElse(null);
        PreviousPoint next = repository.nextAcceptedPoint(session.getId(), recordedAt).orElse(null);
        if (previous != null) {
            double speed = derivedSpeed(previous.recordedAt(), previous.lat(), previous.lon(),
                recordedAt, input.lat(), input.lon());
            derivedSpeed = speed;
            if (speed > teleportSpeedMps) return rejected("GPS_TELEPORT_DETECTED", speed, signatureValid, trustLevel);
            if (speed > maxVehicleSpeedMps) {
                status = GpsQualityStatus.SUSPICIOUS;
                reasons.add("DERIVED_SPEED_TOO_HIGH");
            }
        }
        if (next != null) {
            double forwardSpeed = derivedSpeed(recordedAt, input.lat(), input.lon(),
                next.recordedAt(), next.lat(), next.lon());
            derivedSpeed = derivedSpeed == null ? forwardSpeed : Math.max(derivedSpeed, forwardSpeed);
            if (forwardSpeed > teleportSpeedMps) {
                return rejected("GPS_FORWARD_TELEPORT_DETECTED", forwardSpeed, signatureValid, trustLevel);
            }
            if (forwardSpeed > maxVehicleSpeedMps) {
                status = GpsQualityStatus.SUSPICIOUS;
                reasons.add("FORWARD_DERIVED_SPEED_TOO_HIGH");
            }
        }

        List<RoadMatch> roads = repository.closestScopeRoads(session.getId(), input.lat(), input.lon(), roadAssignmentDistanceMeters);
        RoadMatch selected = roads.isEmpty() ? null : roads.get(0);
        boolean continuityApplied = false;
        if (previous != null && previous.assignedRoadId() != null && !roads.isEmpty()) {
            RoadMatch sameRoad = roads.stream().filter(road -> road.roadId().equals(previous.assignedRoadId()))
                .findFirst().orElse(null);
            if (sameRoad != null && sameRoad.distanceMeters() <= roads.get(0).distanceMeters() + ambiguityMarginMeters * 1.5) {
                selected = sameRoad;
                continuityApplied = true;
            }
        }
        UUID assignedRoad = selected == null ? null : selected.roadId();
        Double assignmentDistance = selected == null ? null : selected.distanceMeters();
        boolean ambiguous = roads.size() > 1
            && roads.get(1).distanceMeters() - roads.get(0).distanceMeters() <= ambiguityMarginMeters
            && !continuityApplied;
        if (roads.isEmpty()) {
            status = GpsQualityStatus.SUSPICIOUS;
            reasons.add("OUTSIDE_FROZEN_ROAD_SCOPE");
        } else if (ambiguous) {
            status = GpsQualityStatus.SUSPICIOUS;
            reasons.add("PARALLEL_ROAD_AMBIGUITY");
        } else if (continuityApplied && !selected.roadId().equals(roads.get(0).roadId())) {
            reasons.add("ROAD_CONTINUITY_HYSTERESIS");
        }
        if (serverSource != GpsPointSource.BROWSER
            && !repository.acceptDeviceSequence(session.getId(), input.deviceId().trim(), input.sequenceNumber())) {
            return rejected("TELEMETRY_SEQUENCE_REPLAY", derivedSpeed, signatureValid, trustLevel);
        }
        if (input.source() != null && input.source() != serverSource) reasons.add("CLIENT_SOURCE_IGNORED");
        return new Decision(status, String.join(",", reasons), derivedSpeed, assignedRoad,
            assignmentDistance, ambiguous, signatureValid, trustLevel);
    }

    private Decision rejected(String reason, Double derivedSpeed, Boolean signatureValid,
                              TelemetryTrustLevel trustLevel) {
        return new Decision(GpsQualityStatus.REJECTED, reason, derivedSpeed, null, null, false,
            signatureValid, trustLevel);
    }

    private TelemetryTrustLevel trustLevel(GpsPointSource source, Boolean signatureValid) {
        if (source == GpsPointSource.BROWSER) return TelemetryTrustLevel.BROWSER_WEAK;
        if (!Boolean.TRUE.equals(signatureValid)) return TelemetryTrustLevel.TRUSTED_SOURCE_UNSIGNED;
        return source == GpsPointSource.DEVICE
            ? TelemetryTrustLevel.HARDWARE_SIGNED : TelemetryTrustLevel.APP_SIGNED;
    }


    private double derivedSpeed(Instant fromTime, double fromLat, double fromLon,
                                Instant toTime, double toLat, double toLon) {
        long millis = Duration.between(fromTime, toTime).toMillis();
        if (millis <= 0) {
            throw DomainException.badRequest("GPS_TIME_NOT_MONOTONIC", "Время GPS-точек должно возрастать.");
        }
        return haversineMeters(fromLat, fromLon, toLat, toLon) / (millis / 1000.0);
    }

    private double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double earth = 6_371_000.0;
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = Math.toRadians(lat2 - lat1), dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
            + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return earth * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    public record Decision(GpsQualityStatus status, String reason, Double derivedSpeedMps,
                           UUID assignedRoadId, Double assignmentDistanceM, boolean ambiguous,
                           Boolean signatureValid, TelemetryTrustLevel trustLevel) {}
}
