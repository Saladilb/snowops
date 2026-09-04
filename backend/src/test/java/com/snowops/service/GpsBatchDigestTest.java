package com.snowops.service;

import com.snowops.common.DomainEnums.GpsPointSource;
import com.snowops.web.ApiModels.GpsPointInput;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GpsBatchDigestTest {
    @Test
    void matchesTheBrowserCanonicalFixtureIncludingExactSecondsAndExponentNumbers() {
        List<GpsPointInput> points = List.of(
            new GpsPointInput(Instant.parse("2026-01-10T10:00:00.000Z"), 0.0000001, -0.0,
                12.5, 2.75, null, null, GpsPointSource.BROWSER, null, null, null),
            new GpsPointInput(Instant.parse("2026-01-10T10:00:05.000Z"), 55.123456789, 49.987654321,
                null, null, 180.0, 0.5, GpsPointSource.BROWSER, "d1", 42L, "abc")
        );

        assertThat(GpsBatchDigest.sha256(points))
            .isEqualTo("09fbbebb082150fa0f12f3299a26360345accb3f19a3a82fdf065b5b334aa63e");
    }
}
