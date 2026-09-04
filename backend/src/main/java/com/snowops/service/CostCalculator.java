package com.snowops.service;

import com.snowops.common.DomainException;
import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.GeoSupport;
import com.snowops.model.GpsPoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

@Component
public class CostCalculator {
    private final double activeSpeedMps;
    private final long gpsGapSeconds;

    public CostCalculator(@Value("${snowops.tracking.active-speed-mps}") double activeSpeedMps,
                          @Value("${snowops.tracking.gps-gap-seconds}") long gpsGapSeconds) {
        this.activeSpeedMps = activeSpeedMps;
        this.gpsGapSeconds = gpsGapSeconds;
    }

    public Result calculate(Instant startedAt,
                            Instant endedAt,
                            long hourlyRateKopecks,
                            int minBillableMinutes,
                            List<GpsPoint> inputPoints) {
        return calculate(startedAt, endedAt, 0, hourlyRateKopecks, minBillableMinutes,
            BillingMode.HOURLY, 0, 0, inputPoints);
    }

    public Result calculate(Instant startedAt,
                            Instant endedAt,
                            long pausedSeconds,
                            long hourlyRateKopecks,
                            int minBillableMinutes,
                            List<GpsPoint> inputPoints) {
        return calculate(startedAt, endedAt, pausedSeconds, hourlyRateKopecks, minBillableMinutes,
            BillingMode.HOURLY, 0, 0, inputPoints);
    }

    public Result calculate(Instant startedAt,
                            Instant endedAt,
                            long pausedSeconds,
                            long hourlyRateKopecks,
                            int minBillableMinutes,
                            BillingMode billingMode,
                            long fixedFeeKopecks,
                            int roundingMinutes,
                            List<GpsPoint> inputPoints) {
        if (startedAt == null || endedAt == null || endedAt.isBefore(startedAt)) {
            throw DomainException.conflict("SESSION_TIME_INVALID", "Для расчёта стоимости у выезда должны быть корректные время начала и завершения.");
        }
        long elapsedSeconds = Math.max(0, Duration.between(startedAt, endedAt).getSeconds());
        long totalSeconds = Math.max(0, elapsedSeconds - Math.max(0, pausedSeconds));
        List<GpsPoint> points = inputPoints.stream()
            .filter(point -> !point.getRecordedAt().isBefore(startedAt) && !point.getRecordedAt().isAfter(endedAt))
            .sorted(Comparator.comparing(GpsPoint::getRecordedAt))
            .toList();

        long activeSeconds = 0;
        for (int index = 1; index < points.size(); index++) {
            GpsPoint previous = points.get(index - 1);
            GpsPoint current = points.get(index);
            long delta = Duration.between(previous.getRecordedAt(), current.getRecordedAt()).getSeconds();
            if (delta <= 0 || delta > gpsGapSeconds) {
                continue;
            }
            if (isMoving(previous, current, delta)) {
                activeSeconds += delta;
            }
        }

        long totalMinutes = ceilMinutes(totalSeconds);
        long activeMinutes = Math.min(totalMinutes, ceilMinutes(activeSeconds));
        long stoppedMinutes = Math.max(0, totalMinutes - activeMinutes);
        long timeBillableMinutes = Math.max(totalMinutes, minBillableMinutes);
        long billableMinutes = roundUpMinutes(timeBillableMinutes, roundingMinutes);
        long timeAmountKopecks = BigDecimal.valueOf(hourlyRateKopecks)
            .multiply(BigDecimal.valueOf(billableMinutes))
            .divide(BigDecimal.valueOf(60), 0, RoundingMode.HALF_UP)
            .longValueExact();
        long safeFixedFee = Math.max(0, fixedFeeKopecks);
        BillingMode safeMode = billingMode == null ? BillingMode.HOURLY : billingMode;
        long amountKopecks = switch (safeMode) {
            case FIXED -> safeFixedFee;
            case HOURLY_WITH_FIXED_FEE -> safeFixedFee + timeAmountKopecks;
            case HOURLY -> timeAmountKopecks;
        };
        return new Result(totalMinutes, activeMinutes, stoppedMinutes, billableMinutes, amountKopecks);
    }

    private boolean isMoving(GpsPoint previous, GpsPoint current, long deltaSeconds) {
        if ((previous.getSpeedMps() != null && previous.getSpeedMps() >= activeSpeedMps)
            || (current.getSpeedMps() != null && current.getSpeedMps() >= activeSpeedMps)) {
            return true;
        }
        double inferredSpeed = GeoSupport.haversineMeters(previous.getPosition(), current.getPosition()) / deltaSeconds;
        return inferredSpeed >= activeSpeedMps;
    }

    private long ceilMinutes(long seconds) {
        return seconds == 0 ? 0 : (seconds + 59) / 60;
    }

    private long roundUpMinutes(long minutes, int roundingMinutes) {
        if (roundingMinutes <= 1 || minutes == 0) {
            return minutes;
        }
        return ((minutes + roundingMinutes - 1) / roundingMinutes) * roundingMinutes;
    }

    public record Result(
        long totalMinutes,
        long activeMovementMinutes,
        long stoppedMinutes,
        long billableMinutes,
        long calculatedAmountKopecks
    ) {
    }
}
