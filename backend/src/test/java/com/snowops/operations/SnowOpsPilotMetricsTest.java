package com.snowops.operations;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SnowOpsPilotMetricsTest {
    @Test
    void refreshPublishesPilotScorecardAndExcludesSyntheticOrInvalidPublicationData() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForMap(anyString())).thenReturn(Map.of(
            "completed_sessions", 12L,
            "published_sessions", 10L,
            "consented_sessions", 11L,
            "manual_coverage_sessions", 3L,
            "gps_lost_sessions", 1L,
            "publication_delay_p50_seconds", 420L
        ));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        SnowOpsPilotMetrics metrics = new SnowOpsPilotMetrics(jdbc, registry);

        metrics.refresh();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForMap(sql.capture());
        assertThat(sql.getValue())
            .contains("ended_at >= now() - interval '30 days'")
            .contains("session_mode = 'REAL'")
            .contains("r.published_at >= w.ended_at");
        assertThat(metrics.snapshot()).containsEntry("completedSessions30d", 12L)
            .containsEntry("publishedSessions30d", 10L)
            .containsEntry("sessionsWithManualCoverage30d", 3L)
            .containsEntry("publicationDelayP50Seconds30d", 420L);
        assertThat(registry.get("snowops_pilot_sessions_completed_30d").gauge().value()).isEqualTo(12d);
        assertThat(registry.get("snowops_pilot_publication_delay_p50_seconds_30d").gauge().value()).isEqualTo(420d);
    }

    @Test
    void failedRefreshKeepsTheLastKnownGoodScorecardAndRefreshTimestamp() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForMap(anyString()))
            .thenReturn(Map.of(
                "completed_sessions", 4L,
                "published_sessions", 3L,
                "consented_sessions", 4L,
                "manual_coverage_sessions", 1L,
                "gps_lost_sessions", 0L,
                "publication_delay_p50_seconds", 60L
            ))
            .thenThrow(new IllegalStateException("database unavailable"));
        SnowOpsPilotMetrics metrics = new SnowOpsPilotMetrics(jdbc, new SimpleMeterRegistry());

        metrics.refresh();
        Map<String, Long> knownGood = metrics.snapshot();
        metrics.refresh();

        assertThat(metrics.snapshot()).isEqualTo(knownGood);
        assertThat(knownGood.get("refreshedAtEpochSeconds")).isPositive();
    }
}
