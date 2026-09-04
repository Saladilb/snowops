package com.snowops.operations;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Low-cardinality outcome metrics for deciding whether the pilot reduces manual work and disputes.
 * Explicitly marked test sessions are excluded so demonstrations cannot improve the scorecard.
 */
@Component
public class SnowOpsPilotMetrics {
    private static final Logger log = LoggerFactory.getLogger(SnowOpsPilotMetrics.class);

    private final JdbcTemplate jdbcTemplate;
    private final AtomicLong completedSessions30d = new AtomicLong();
    private final AtomicLong publishedSessions30d = new AtomicLong();
    private final AtomicLong sessionsWithDriverConsent30d = new AtomicLong();
    private final AtomicLong sessionsWithManualCoverage30d = new AtomicLong();
    private final AtomicLong sessionsEndingWithGpsLost30d = new AtomicLong();
    private final AtomicLong publicationDelayP50Seconds30d = new AtomicLong();
    private volatile long refreshedAtEpochSeconds;

    public SnowOpsPilotMetrics(JdbcTemplate jdbcTemplate, MeterRegistry registry) {
        this.jdbcTemplate = jdbcTemplate;
        register(registry, "snowops_pilot_sessions_completed_30d", "Non-test sessions completed during the last 30 days", completedSessions30d);
        register(registry, "snowops_pilot_sessions_published_30d", "Non-test public reports published during the last 30 days", publishedSessions30d);
        register(registry, "snowops_pilot_sessions_driver_consent_30d", "Non-test sessions with recorded driver consent during the last 30 days", sessionsWithDriverConsent30d);
        register(registry, "snowops_pilot_sessions_manual_coverage_30d", "Non-test sessions requiring at least one manual coverage decision during the last 30 days", sessionsWithManualCoverage30d);
        register(registry, "snowops_pilot_sessions_gps_lost_30d", "Non-test sessions whose final GPS health is LOST during the last 30 days", sessionsEndingWithGpsLost30d);
        register(registry, "snowops_pilot_publication_delay_p50_seconds_30d", "Median delay from session completion to public report publication during the last 30 days", publicationDelayP50Seconds30d);
        Gauge.builder("snowops_pilot_metrics_last_refresh_seconds", this, value -> value.refreshedAtEpochSeconds)
            .description("Unix timestamp of the last successful pilot metrics refresh")
            .register(registry);
    }

    private void register(MeterRegistry registry, String name, String description, AtomicLong value) {
        Gauge.builder(name, value, AtomicLong::get).description(description).register(registry);
    }

    @Scheduled(initialDelayString = "${snowops.metrics.initial-delay-ms:15000}",
        fixedDelayString = "${snowops.metrics.refresh-delay-ms:30000}")
    public void refresh() {
        try {
            Map<String, Object> values = jdbcTemplate.queryForMap("""
                WITH real_sessions AS (
                    SELECT *
                    FROM work_sessions
                    WHERE ended_at >= now() - interval '30 days'
                      AND session_mode = 'REAL'
                ), public_publications AS (
                    SELECT DISTINCT ON (r.work_session_id)
                           r.work_session_id, r.published_at, w.ended_at
                    FROM reports r
                    JOIN work_sessions w ON w.id = r.work_session_id
                    WHERE r.type = 'PUBLIC'
                      AND r.status = 'PUBLISHED'
                      AND r.published_at >= now() - interval '30 days'
                      AND w.ended_at IS NOT NULL
                      AND r.published_at >= w.ended_at
                      AND w.session_mode = 'REAL'
                    ORDER BY r.work_session_id, r.published_at DESC
                )
                SELECT
                  (SELECT count(*) FROM real_sessions WHERE status IN ('COMPLETED','REVIEWED','PUBLISHED')) AS completed_sessions,
                  (SELECT count(*) FROM public_publications) AS published_sessions,
                  (SELECT count(*) FROM real_sessions WHERE driver_consent_accepted_at IS NOT NULL) AS consented_sessions,
                  (SELECT count(DISTINCT sc.work_session_id)
                     FROM segment_coverages sc
                     JOIN real_sessions w ON w.id = sc.work_session_id
                    WHERE sc.manual_override = true) AS manual_coverage_sessions,
                  (SELECT count(*) FROM real_sessions WHERE gps_health_status = 'LOST') AS gps_lost_sessions,
                  (SELECT COALESCE(EXTRACT(EPOCH FROM percentile_cont(0.5) WITHIN GROUP
                           (ORDER BY p.published_at - p.ended_at)), 0)
                     FROM public_publications p) AS publication_delay_p50_seconds
                """);
            completedSessions30d.set(number(values, "completed_sessions"));
            publishedSessions30d.set(number(values, "published_sessions"));
            sessionsWithDriverConsent30d.set(number(values, "consented_sessions"));
            sessionsWithManualCoverage30d.set(number(values, "manual_coverage_sessions"));
            sessionsEndingWithGpsLost30d.set(number(values, "gps_lost_sessions"));
            publicationDelayP50Seconds30d.set(number(values, "publication_delay_p50_seconds"));
            refreshedAtEpochSeconds = System.currentTimeMillis() / 1000;
        } catch (RuntimeException exception) {
            log.warn("SnowOps pilot metrics refresh failed", exception);
        }
    }

    public Map<String, Long> snapshot() {
        Map<String, Long> values = new LinkedHashMap<>();
        values.put("completedSessions30d", completedSessions30d.get());
        values.put("publishedSessions30d", publishedSessions30d.get());
        values.put("sessionsWithDriverConsent30d", sessionsWithDriverConsent30d.get());
        values.put("sessionsWithManualCoverage30d", sessionsWithManualCoverage30d.get());
        values.put("sessionsEndingWithGpsLost30d", sessionsEndingWithGpsLost30d.get());
        values.put("publicationDelayP50Seconds30d", publicationDelayP50Seconds30d.get());
        values.put("refreshedAtEpochSeconds", refreshedAtEpochSeconds);
        return values;
    }

    private long number(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
