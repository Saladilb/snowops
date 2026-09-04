package com.snowops.service;

import com.snowops.common.DomainEnums.CoverageStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CoverageServiceLogicTest {
    @Test
    void countsEachGpsGapExactlyOnce() {
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        assertThat(CoverageService.countGpsGaps(List.of(
            start,
            start.plusSeconds(30),
            start.plusSeconds(200),
            start.plusSeconds(220),
            start.plusSeconds(500)
        ), 120)).isEqualTo(2);
    }

    @Test
    void manualFinalStatusControlsCompatibilityPercentage() {
        assertThat(CoverageService.effectiveFinalCoveragePercent(CoverageStatus.COVERED, 42.3)).isEqualTo(100);
        assertThat(CoverageService.effectiveFinalCoveragePercent(CoverageStatus.NOT_COVERED, 91.7)).isZero();
        assertThat(CoverageService.effectiveFinalCoveragePercent(CoverageStatus.UNREACHABLE, 91.7)).isZero();
        assertThat(CoverageService.effectiveFinalCoveragePercent(CoverageStatus.PARTIALLY_COVERED, 47.26)).isEqualTo(47.3);
        assertThat(CoverageService.effectiveFinalCoveragePercent(CoverageStatus.DISPUTED, 47.26)).isEqualTo(47.3);
    }
}
