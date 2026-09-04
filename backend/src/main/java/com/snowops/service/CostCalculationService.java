package com.snowops.service;

import com.snowops.data.TrackingRecords;

import com.snowops.common.DomainEnums.ApprovalStatus;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.CostCalculation;
import com.snowops.model.WorkSession;
import com.snowops.model.GpsPoint;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CostCalculationService {
    private final SnowOpsRepository repository;
    private final TrackingRepository trackingRepository;
    private final WorkResultRepository resultRepository;
    private final CostCalculator calculator;
    private final FinancialDecisionService financialDecisionService;

    public CostCalculationService(SnowOpsRepository repository,
                                  TrackingRepository trackingRepository,
                                  WorkResultRepository resultRepository,
                                  CostCalculator calculator,
                                  FinancialDecisionService financialDecisionService) {
        this.repository = repository;
        this.trackingRepository = trackingRepository;
        this.resultRepository = resultRepository;
        this.calculator = calculator;
        this.financialDecisionService = financialDecisionService;
    }

    @Transactional
    public CostCalculation calculate(WorkSession session) {
        var pauses = trackingRepository.pauseIntervals(session.getId());
        List<GpsPoint> billablePoints = trackingRepository.gpsPoints(session.getId()).stream()
            .filter(point -> pauses.stream().noneMatch(pause -> pause.contains(point.getRecordedAt())))
            .toList();
        CostCalculator.Result result = calculator.calculate(
            session.getStartedAt(), session.getEndedAt(), session.getPausedSeconds(), session.getHourlyRateKopecks(),
            session.getMinBillableMinutes(), session.getBillingMode(), session.getFixedFeeKopecks(),
            session.getRoundingMinutes(), billablePoints);
        CostCalculation cost = resultRepository.cost(session.getId()).orElseGet(CostCalculation::new);
        if (cost.getId() == null) {
            cost.setWorkSession(session);
        }
        cost.setStartedAt(session.getStartedAt());
        cost.setEndedAt(session.getEndedAt());
        cost.setTotalMinutes(result.totalMinutes());
        cost.setActiveMovementMinutes(result.activeMovementMinutes());
        cost.setStoppedMinutes(result.stoppedMinutes());
        cost.setBillableMinutes(result.billableMinutes());
        cost.setHourlyRateKopecks(session.getHourlyRateKopecks());
        cost.setMinBillableMinutes(session.getMinBillableMinutes());
        cost.setBillingMode(session.getBillingMode());
        cost.setFixedFeeKopecks(session.getFixedFeeKopecks());
        cost.setRoundingMinutes(session.getRoundingMinutes());
        long nightMinutes = calculateNightMinutes(session, pauses);
        int nightMultiplierBps = Math.max(10000, session.getNightRateMultiplierBps());
        cost.setNightMinutes(nightMinutes);
        cost.setNightRateMultiplierBps(nightMultiplierBps);
        long recalculatedAmount = applyNightRate(session, result, nightMinutes, nightMultiplierBps);
        if (cost.getId() != null && cost.getApprovalStatus() != null
            && cost.getApprovalStatus() != ApprovalStatus.DRAFT
            && cost.getCalculatedAmountKopecks() != recalculatedAmount) {
            financialDecisionService.invalidate(cost);
        }
        cost.setCalculatedAmountKopecks(recalculatedAmount);
        if (cost.getApprovalStatus() == null) {
            cost.setApprovalStatus(ApprovalStatus.DRAFT);
        }
        return repository.save(cost);
    }
    private long applyNightRate(WorkSession session, CostCalculator.Result result, long nightMinutes, int multiplierBps) {
        if (session.getBillingMode() == com.snowops.common.DomainEnums.BillingMode.FIXED) {
            return Math.max(0, session.getFixedFeeKopecks());
        }
        long billable = result.billableMinutes();
        long premiumMinutes = Math.min(billable, Math.max(0, nightMinutes));
        long dayMinutes = Math.max(0, billable - premiumMinutes);
        BigDecimal hourly = BigDecimal.valueOf(session.getHourlyRateKopecks());
        long timeAmount = hourly.multiply(BigDecimal.valueOf(dayMinutes))
            .add(hourly.multiply(BigDecimal.valueOf(premiumMinutes))
                .multiply(BigDecimal.valueOf(multiplierBps))
                .divide(BigDecimal.valueOf(10000), 8, RoundingMode.HALF_UP))
            .divide(BigDecimal.valueOf(60), 0, RoundingMode.HALF_UP)
            .longValueExact();
        return session.getBillingMode() == com.snowops.common.DomainEnums.BillingMode.HOURLY_WITH_FIXED_FEE
            ? Math.addExact(Math.max(0, session.getFixedFeeKopecks()), timeAmount) : timeAmount;
    }

    private long calculateNightMinutes(WorkSession session, List<TrackingRecords.PauseInterval> pauses) {
        if (session.getStartedAt() == null || session.getEndedAt() == null || session.getTariffSnapshot() == null) return 0;
        LocalTime start = session.getTariffSnapshot().getNightStartsAt();
        LocalTime end = session.getTariffSnapshot().getNightEndsAt();
        if (start == null || end == null || start.equals(end)) return 0;
        ZoneId zone = ZoneId.of(session.getSettlement().getTimezone());
        Instant cursor = session.getStartedAt();
        long seconds = 0;
        while (cursor.isBefore(session.getEndedAt())) {
            Instant next = cursor.plusSeconds(Math.min(60, Duration.between(cursor, session.getEndedAt()).getSeconds()));
            Instant sample = cursor.plusSeconds(Math.max(0, Duration.between(cursor, next).getSeconds() / 2));
            boolean paused = pauses.stream().anyMatch(pause -> pause.contains(sample));
            ZonedDateTime local = sample.atZone(zone);
            LocalTime time = local.toLocalTime();
            boolean night = start.isBefore(end)
                ? !time.isBefore(start) && time.isBefore(end)
                : !time.isBefore(start) || time.isBefore(end);
            if (!paused && night) seconds += Duration.between(cursor, next).getSeconds();
            cursor = next;
        }
        return seconds == 0 ? 0 : (seconds + 59) / 60;
    }

}

