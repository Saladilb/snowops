package com.snowops.service;

import com.snowops.common.GeoSupport;
import com.snowops.model.GpsPoint;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CostCalculatorTest {
    private final CostCalculator calculator = new CostCalculator(0.4, 300);

    @Test
    void separatesMovementAndStopAndCalculatesExactKopecks() {
        Instant start = Instant.parse("2026-01-12T07:00:00Z");
        GpsPoint first = point(start, 55.75, 37.61, 2.0);
        GpsPoint second = point(start.plus(60, ChronoUnit.MINUTES), 55.76, 37.62, 2.0);

        CostCalculator.Result result = calculator.calculate(
            start, start.plus(120, ChronoUnit.MINUTES), 300_000, 0, List.of(first, second));

        assertThat(result.totalMinutes()).isEqualTo(120);
        assertThat(result.activeMovementMinutes()).isEqualTo(0); // 60-minute interval is a GPS gap, not movement evidence.
        assertThat(result.stoppedMinutes()).isEqualTo(120);
        assertThat(result.calculatedAmountKopecks()).isEqualTo(600_000);
    }

    @Test
    void appliesMinimumBillableTime() {
        Instant start = Instant.parse("2026-01-12T07:00:00Z");
        CostCalculator.Result result = calculator.calculate(
            start, start.plus(30, ChronoUnit.MINUTES), 300_000, 120, List.of());

        assertThat(result.totalMinutes()).isEqualTo(30);
        assertThat(result.billableMinutes()).isEqualTo(120);
        assertThat(result.calculatedAmountKopecks()).isEqualTo(600_000);
    }


    @Test
    void excludesPausedSecondsFromBillableElapsedTime() {
        Instant start = Instant.parse("2026-01-12T07:00:00Z");

        CostCalculator.Result result = calculator.calculate(
            start, start.plus(120, ChronoUnit.MINUTES), 30 * 60, 300_000, 0, List.of());

        assertThat(result.totalMinutes()).isEqualTo(90);
        assertThat(result.billableMinutes()).isEqualTo(90);
        assertThat(result.calculatedAmountKopecks()).isEqualTo(450_000);
    }

    private GpsPoint point(Instant time, double lat, double lon, double speed) {
        GpsPoint point = new GpsPoint();
        point.setRecordedAt(time);
        point.setPosition(GeoSupport.point(lat, lon));
        point.setSpeedMps(speed);
        return point;
    }
}

