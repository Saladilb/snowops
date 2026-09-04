package com.snowops.service;

import com.snowops.data.TrackingRecords;

import com.snowops.common.DomainException;
import com.snowops.common.DomainEnums.CoverageDecisionSource;
import com.snowops.common.DomainEnums.CoverageMethod;
import com.snowops.common.DomainEnums.CoverageStatus;
import com.snowops.common.DomainEnums.GpsQualityStatus;
import com.snowops.common.DomainEnums.TelemetryTrustLevel;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.TrackingRecords.CoverageCandidate;
import com.snowops.data.TrackingRecords.SessionCoverageCandidate;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.RoadSegment;
import com.snowops.model.SegmentCoverage;
import com.snowops.model.WorkSession;
import com.snowops.model.WorkSessionRoadScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class CoverageService {
    private final SnowOpsRepository repository;
    private final OperationsRepository operationsRepository;
    private final TrackingRepository trackingRepository;
    private final WorkResultRepository resultRepository;
    private final double distanceMeters;
    private final double maxAccuracyMeters;
    private final double disputedAverageAccuracyMeters;
    private final double coveredThresholdPercent;
    private final double partialThresholdPercent;
    private final long gapThresholdSeconds;

    public CoverageService(SnowOpsRepository repository,
                           OperationsRepository operationsRepository,
                           TrackingRepository trackingRepository,
                           WorkResultRepository resultRepository,
                           @Value("${snowops.tracking.coverage-distance-meters}") double distanceMeters,
                           @Value("${snowops.tracking.max-accuracy-meters}") double maxAccuracyMeters,
                           @Value("${snowops.tracking.disputed-average-accuracy-meters:60}") double disputedAverageAccuracyMeters,
                           @Value("${snowops.tracking.covered-threshold-percent:70}") double coveredThresholdPercent,
                           @Value("${snowops.tracking.partial-threshold-percent:30}") double partialThresholdPercent,
                           @Value("${snowops.tracking.coverage-gap-seconds:120}") long gapThresholdSeconds) {
        this.repository = repository;
        this.operationsRepository = operationsRepository;
        this.trackingRepository = trackingRepository;
        this.resultRepository = resultRepository;
        if (distanceMeters <= 0 || maxAccuracyMeters <= 0 || disputedAverageAccuracyMeters <= 0) {
            throw new IllegalArgumentException("Coverage distances and accuracy thresholds must be positive");
        }
        if (partialThresholdPercent < 0 || coveredThresholdPercent > 100 || partialThresholdPercent >= coveredThresholdPercent) {
            throw new IllegalArgumentException("Coverage thresholds must satisfy 0 <= partial < covered <= 100");
        }
        if (gapThresholdSeconds <= 0) throw new IllegalArgumentException("Coverage gap threshold must be positive");
        this.distanceMeters = distanceMeters;
        this.maxAccuracyMeters = maxAccuracyMeters;
        this.disputedAverageAccuracyMeters = disputedAverageAccuracyMeters;
        this.coveredThresholdPercent = coveredThresholdPercent;
        this.partialThresholdPercent = partialThresholdPercent;
        this.gapThresholdSeconds = gapThresholdSeconds;
    }

    /** One scope query + one GPS query + one existing-coverage query for the whole session. */
    @Transactional
    public List<SegmentCoverage> calculate(WorkSession session) {
        List<WorkSessionRoadScope> scopes = operationsRepository.roadScope(session.getId());
        if (scopes.isEmpty()) {
            throw DomainException.conflict("ROAD_SCOPE_MISSING", "Для выезда не зафиксирован состав дорог.");
        }
        Map<UUID, List<CoverageCandidate>> candidates = trackingRepository
            .coverageCandidatesForSession(session.getId(), distanceMeters, maxAccuracyMeters).stream()
            .collect(Collectors.groupingBy(SessionCoverageCandidate::roadId,
                Collectors.mapping(item -> new CoverageCandidate(item.fraction(), item.recordedAt(), item.accuracyM(),
                    item.speedMps(), item.qualityStatus(), item.ambiguous(), item.trustLevel()), Collectors.toList())));
        Map<UUID, Integer> lowAccuracy = trackingRepository.lowAccuracyCountsForSession(session.getId(), maxAccuracyMeters);
        Map<UUID, SegmentCoverage> existing = resultRepository.coverages(session.getId()).stream()
            .collect(Collectors.toMap(item -> item.getRoadSegment().getId(), item -> item));

        List<SegmentCoverage> result = new ArrayList<>(scopes.size());
        for (WorkSessionRoadScope scope : scopes) {
            UUID roadId = scope.getRoadSegment().getId();
            SegmentCoverage coverage = existing.getOrDefault(roadId, new SegmentCoverage());
            if (coverage.getId() == null) {
                coverage.setWorkSession(session);
                coverage.setRoadSegment(scope.getRoadSegment());
                coverage.setDecisionSource(CoverageDecisionSource.AUTOMATIC);
                coverage.setManualOverride(false);
            }
            applyCalculation(coverage, scope, candidates.getOrDefault(roadId, List.of()), lowAccuracy.getOrDefault(roadId, 0));
            repository.save(coverage);
            result.add(coverage);
        }
        return result;
    }

    @Transactional
    public SegmentCoverage override(UUID sessionId, UUID roadId, CoverageStatus status, String notes) {
        return override(sessionId, roadId, status, notes, "admin");
    }

    @Transactional
    public SegmentCoverage override(UUID sessionId, UUID roadId, CoverageStatus status, String notes, String actor) {
        WorkSession session = repository.require(WorkSession.class, sessionId);
        RoadSegment road = repository.require(RoadSegment.class, roadId);
        WorkSessionRoadScope scope = operationsRepository.roadScope(sessionId).stream()
            .filter(item -> item.getRoadSegment().getId().equals(roadId)).findFirst()
            .orElseThrow(() -> DomainException.badRequest("COVERAGE_ROAD_OUT_OF_SCOPE", "Улица не входит в зафиксированный состав выезда."));
        SegmentCoverage coverage = resultRepository.coverage(sessionId, roadId).orElseGet(SegmentCoverage::new);
        if (coverage.getId() == null) {
            coverage.setWorkSession(session);
            coverage.setRoadSegment(road);
            coverage.setRoadNameSnapshot(scope.getRoadNameSnapshot());
            coverage.setPrioritySnapshot(scope.getPrioritySnapshot().name());
            coverage.setAutomaticStatus(CoverageStatus.NOT_COVERED);
            coverage.setAutomaticCoveragePercent(0);
            coverage.setAutomaticEvidenceScore(0);
            coverage.setCoveragePercent(0);
            coverage.setGpsPointsCount(0);
            coverage.setEvidenceScore(0);
        }
        coverage.setFinalStatus(status);
        coverage.setCoverageStatus(status); // compatibility field mirrors the final decision.
        coverage.setCoveragePercent(effectiveFinalCoveragePercent(status, coverage.getAutomaticCoveragePercent()));
        coverage.setDecisionSource(CoverageDecisionSource.MANUAL);
        coverage.setManualOverride(true);
        coverage.setCoverageMethod(CoverageMethod.MANUAL_OVERRIDE);
        coverage.setOverrideReason(notes == null || notes.isBlank() ? "Скорректировано ответственным вручную." : notes.trim());
        coverage.setOverrideBy(actor == null || actor.isBlank() ? "admin" : actor);
        coverage.setOverrideAt(Instant.now());
        coverage.setNotes(coverage.getOverrideReason());
        coverage.setConfidenceReason("Итоговый статус установлен вручную. Автоматическая GPS-оценка хранится отдельно и продолжает пересчитываться.");
        coverage.setCalculatedAt(Instant.now());
        return repository.save(coverage);
    }

    public double configuredDistanceMeters() { return distanceMeters; }

    private void applyCalculation(SegmentCoverage coverage, WorkSessionRoadScope scope,
                                  List<CoverageCandidate> candidates, int lowAccuracyPoints) {
        double percent = coveragePercent(scope.getLengthSnapshot(), candidates);
        double averageAccuracy = candidates.stream().filter(item -> item.accuracyM() != null)
            .mapToDouble(CoverageCandidate::accuracyM).average().orElse(distanceMeters);
        int uniquePositions = uniquePositions(candidates);
        int suspicious = (int) candidates.stream().filter(item -> item.qualityStatus() == GpsQualityStatus.SUSPICIOUS).count();
        int ambiguous = (int) candidates.stream().filter(CoverageCandidate::ambiguous).count();
        int trusted = (int) candidates.stream().filter(item -> item.trustLevel() == TelemetryTrustLevel.APP_SIGNED
            || item.trustLevel() == TelemetryTrustLevel.HARDWARE_SIGNED).count();
        int weak = candidates.size() - trusted;
        CoverageStatus automatic;
        if (candidates.isEmpty()) automatic = CoverageStatus.NOT_COVERED;
        else if (uniquePositions < 2 || averageAccuracy > disputedAverageAccuracyMeters
            || suspicious * 2 > candidates.size() || ambiguous * 2 > candidates.size()) automatic = CoverageStatus.DISPUTED;
        else if (percent >= coveredThresholdPercent) automatic = CoverageStatus.COVERED;
        else if (percent >= partialThresholdPercent) automatic = CoverageStatus.PARTIALLY_COVERED;
        else automatic = CoverageStatus.NOT_COVERED;

        double qualityPenalty = suspicious * 2.5 + ambiguous * 1.5;
        double rawScore = Math.max(0, Math.min(100,
            percent * 0.6 + Math.min(20, uniquePositions * 2.5) + Math.max(0, 20 - averageAccuracy / 3) - qualityPenalty));
        double trustFactor = candidates.isEmpty() ? 0 : (trusted + weak * 0.45) / candidates.size();
        double score = Math.min(100, rawScore * (0.55 + trustFactor * 0.45));
        int gaps = gpsGapCount(candidates);
        long matchedDurationSeconds = matchedDurationSeconds(candidates);
        PassStats passes = passStats(candidates, scope.getLengthSnapshot());

        coverage.setRoadNameSnapshot(scope.getRoadNameSnapshot());
        coverage.setPrioritySnapshot(scope.getPrioritySnapshot().name());
        coverage.setAutomaticStatus(automatic);
        coverage.setAutomaticCoveragePercent(round(percent));
        coverage.setAutomaticEvidenceScore(round(score));
        if (coverage.getDecisionSource() != CoverageDecisionSource.MANUAL) {
            coverage.setDecisionSource(CoverageDecisionSource.AUTOMATIC);
            coverage.setFinalStatus(automatic);
            coverage.setCoverageStatus(automatic);
            coverage.setManualOverride(false);
            coverage.setCoverageMethod(CoverageMethod.GPS_PROXIMITY);
            coverage.setNotes(null);
        }
        coverage.setCoveragePercent(coverage.isManualOverride()
            ? effectiveFinalCoveragePercent(coverage.getFinalStatus(), coverage.getAutomaticCoveragePercent())
            : coverage.getAutomaticCoveragePercent());
        coverage.setFirstSeenAt(candidates.isEmpty() ? null : candidates.get(0).recordedAt());
        coverage.setLastSeenAt(candidates.isEmpty() ? null : candidates.get(candidates.size() - 1).recordedAt());
        coverage.setGpsPointsCount(candidates.size());
        coverage.setEvidenceScore(round(score));
        coverage.setMatchedDistanceMeters(round(scope.getLengthSnapshot() * percent / 100.0));
        coverage.setMatchedDurationSeconds(matchedDurationSeconds);
        coverage.setLowAccuracyPointsCount(lowAccuracyPoints);
        coverage.setGpsGapCount(gaps);
        coverage.setPassCount(passes.count());
        coverage.setLongestContinuousPassMeters(round(passes.longestMeters()));
        coverage.setAmbiguousPointsCount(ambiguous);
        coverage.setSuspiciousPointsCount(suspicious);
        coverage.setTrustedPointsCount(trusted);
        coverage.setWeakPointsCount(weak);
        coverage.setConfidenceReason(confidenceReason(automatic, candidates.size(), uniquePositions, averageAccuracy,
            lowAccuracyPoints, gaps, matchedDurationSeconds, suspicious, ambiguous, trusted, weak, passes));
        coverage.setCalculatedAt(Instant.now());
    }

    private double coveragePercent(double roadLengthMeters, List<CoverageCandidate> candidates) {
        if (roadLengthMeters <= 0 || candidates.isEmpty()) return 0;
        List<Interval> intervals = candidates.stream().map(candidate -> {
            double halfWindowMeters = candidate.speedMps() == null ? 18 : Math.max(12, Math.min(30, 12 + candidate.speedMps() * 4));
            double halfFraction = halfWindowMeters / roadLengthMeters;
            return new Interval(Math.max(0, candidate.fraction() - halfFraction), Math.min(1, candidate.fraction() + halfFraction));
        }).sorted(Comparator.comparingDouble(Interval::start)).toList();
        double covered = 0, start = intervals.get(0).start(), end = intervals.get(0).end();
        for (int index = 1; index < intervals.size(); index++) {
            Interval current = intervals.get(index);
            if (current.start() <= end) end = Math.max(end, current.end());
            else { covered += end - start; start = current.start(); end = current.end(); }
        }
        return Math.min(100, (covered + end - start) * 100);
    }

    private int uniquePositions(List<CoverageCandidate> candidates) {
        List<Double> fractions = candidates.stream().map(CoverageCandidate::fraction).sorted().toList();
        int unique = 0; Double last = null;
        for (Double fraction : fractions) if (last == null || Math.abs(fraction - last) >= 0.005) { unique++; last = fraction; }
        return unique;
    }

    private int gpsGapCount(List<CoverageCandidate> candidates) {
        return countGpsGaps(candidates.stream().map(CoverageCandidate::recordedAt).toList(), gapThresholdSeconds);
    }

    static int countGpsGaps(List<Instant> recordedAt, long thresholdSeconds) {
        int gaps = 0;
        for (int i = 1; i < recordedAt.size(); i++) {
            if (Duration.between(recordedAt.get(i - 1), recordedAt.get(i)).getSeconds() > thresholdSeconds) gaps++;
        }
        return gaps;
    }

    static double effectiveFinalCoveragePercent(CoverageStatus finalStatus, double automaticPercent) {
        if (finalStatus == null) return roundStatic(automaticPercent);
        return switch (finalStatus) {
            case COVERED -> 100;
            case PARTIALLY_COVERED, DISPUTED -> roundStatic(automaticPercent);
            case NOT_COVERED, UNREACHABLE, IGNORED -> 0;
        };
    }

    private static double roundStatic(double value) { return Math.round(value * 10.0) / 10.0; }

    private long matchedDurationSeconds(List<CoverageCandidate> candidates) {
        long total = 0;
        for (int i = 1; i < candidates.size(); i++) {
            long seconds = Duration.between(candidates.get(i - 1).recordedAt(), candidates.get(i).recordedAt()).getSeconds();
            if (seconds > 0 && seconds <= gapThresholdSeconds) total += Math.min(seconds, 60);
        }
        return total;
    }

    private PassStats passStats(List<CoverageCandidate> candidates, double roadLength) {
        if (candidates.isEmpty()) return new PassStats(0, 0);
        int count = 1; double longest = 0; double min = candidates.get(0).fraction(), max = min;
        for (int i = 1; i < candidates.size(); i++) {
            CoverageCandidate previous = candidates.get(i - 1), current = candidates.get(i);
            long gap = Duration.between(previous.recordedAt(), current.recordedAt()).getSeconds();
            boolean split = gap > gapThresholdSeconds || Math.abs(current.fraction() - previous.fraction()) > 0.25;
            if (split) { longest = Math.max(longest, (max - min) * roadLength); count++; min = max = current.fraction(); }
            else { min = Math.min(min, current.fraction()); max = Math.max(max, current.fraction()); }
        }
        return new PassStats(count, Math.max(longest, (max - min) * roadLength));
    }

    private String confidenceReason(CoverageStatus status, int points, int uniquePositions, double averageAccuracy,
                                    int lowAccuracyPoints, int gaps, long durationSeconds, int suspicious,
                                    int ambiguous, int trusted, int weak, PassStats passes) {
        return "Batch map-matching: automatic=" + status + ", points=" + points + ", unique=" + uniquePositions
            + ", avgAccuracy=" + round(averageAccuracy) + "m, lowAccuracy=" + lowAccuracyPoints
            + ", suspicious=" + suspicious + ", ambiguous=" + ambiguous + ", trusted=" + trusted
            + ", weak=" + weak + ", gaps=" + gaps
            + ", matchedSeconds=" + durationSeconds + ", passes=" + passes.count()
            + ", longestPass=" + round(passes.longestMeters()) + "m.";
    }

    private double round(double value) { return Math.round(value * 10.0) / 10.0; }
    private record Interval(double start, double end) {}
    private record PassStats(int count, double longestMeters) {}
}
