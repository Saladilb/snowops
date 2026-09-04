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
 * Low-cardinality operational gauges used by the pilot dashboard and alerts.
 * Values are refreshed in one bounded query batch instead of querying PostgreSQL on every scrape.
 */
@Component
public class SnowOpsOperationalMetrics {
    private static final Logger log = LoggerFactory.getLogger(SnowOpsOperationalMetrics.class);

    private final JdbcTemplate jdbcTemplate;
    private final AtomicLong activeSessions = new AtomicLong();
    private final AtomicLong gpsLostSessions = new AtomicLong();
    private final AtomicLong coverageBacklog = new AtomicLong();
    private final AtomicLong notificationBacklog = new AtomicLong();
    private final AtomicLong notificationFailed = new AtomicLong();
    private final AtomicLong mediaBacklog = new AtomicLong();
    private final AtomicLong unpublishedCompletedSessions = new AtomicLong();
    private volatile long refreshedAtEpochSeconds;

    public SnowOpsOperationalMetrics(JdbcTemplate jdbcTemplate, MeterRegistry registry) {
        this.jdbcTemplate = jdbcTemplate;
        register(registry, "snowops_sessions_active", "Active or paused work sessions", activeSessions);
        register(registry, "snowops_sessions_gps_lost", "Active sessions whose server-side GPS health is LOST", gpsLostSessions);
        register(registry, "snowops_coverage_recalculation_backlog", "Sessions waiting for coverage recalculation", coverageBacklog);
        register(registry, "snowops_notification_backlog", "Pending, retry or currently sending notification deliveries", notificationBacklog);
        register(registry, "snowops_notification_failed", "Permanently failed notification deliveries", notificationFailed);
        register(registry, "snowops_media_reconciliation_backlog", "Media storage objects awaiting reconciliation", mediaBacklog);
        register(registry, "snowops_sessions_completed_unpublished", "Completed or reviewed sessions not yet published", unpublishedCompletedSessions);
        Gauge.builder("snowops_operational_metrics_last_refresh_seconds", this, value -> value.refreshedAtEpochSeconds)
            .description("Unix timestamp of the last successful operational metrics refresh")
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
                SELECT
                  (SELECT count(*) FROM work_sessions WHERE status IN ('ACTIVE','PAUSED')) AS active_sessions,
                  (SELECT count(*) FROM work_sessions WHERE status = 'ACTIVE' AND gps_health_status = 'LOST') AS gps_lost_sessions,
                  (SELECT count(*) FROM work_sessions WHERE coverage_recalc_requested_at IS NOT NULL) AS coverage_backlog,
                  (SELECT count(*) FROM notification_outbox WHERE status IN ('PENDING','RETRY','SENDING')) AS notification_backlog,
                  (SELECT count(*) FROM notification_outbox WHERE status = 'FAILED') AS notification_failed,
                  (SELECT count(*) FROM media_storage_objects WHERE status IN ('STAGING','DELETE_PENDING','ORPHANED')) AS media_backlog,
                  (SELECT count(*) FROM work_sessions WHERE status IN ('COMPLETED','REVIEWED')) AS unpublished_completed_sessions
                """);
            activeSessions.set(number(values, "active_sessions"));
            gpsLostSessions.set(number(values, "gps_lost_sessions"));
            coverageBacklog.set(number(values, "coverage_backlog"));
            notificationBacklog.set(number(values, "notification_backlog"));
            notificationFailed.set(number(values, "notification_failed"));
            mediaBacklog.set(number(values, "media_backlog"));
            unpublishedCompletedSessions.set(number(values, "unpublished_completed_sessions"));
            refreshedAtEpochSeconds = System.currentTimeMillis() / 1000;
        } catch (RuntimeException exception) {
            log.warn("SnowOps operational metrics refresh failed", exception);
        }
    }

    public Map<String, Long> snapshot() {
        Map<String, Long> values = new LinkedHashMap<>();
        values.put("activeSessions", activeSessions.get());
        values.put("gpsLostSessions", gpsLostSessions.get());
        values.put("coverageBacklog", coverageBacklog.get());
        values.put("notificationBacklog", notificationBacklog.get());
        values.put("notificationFailed", notificationFailed.get());
        values.put("mediaBacklog", mediaBacklog.get());
        values.put("unpublishedCompletedSessions", unpublishedCompletedSessions.get());
        values.put("refreshedAtEpochSeconds", refreshedAtEpochSeconds);
        return values;
    }

    private long number(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
