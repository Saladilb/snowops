package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
public class GpsHealthMonitorService {
    @PersistenceContext private EntityManager entityManager;
    private final AuditService auditService;
    private final long delayedSeconds;
    private final long lostSeconds;

    public GpsHealthMonitorService(AuditService auditService,
                                   @Value("${snowops.tracking.gps-delayed-seconds:60}") long delayedSeconds,
                                   @Value("${snowops.tracking.gps-lost-seconds:120}") long lostSeconds) {
        this.auditService = auditService;
        if (delayedSeconds <= 0 || lostSeconds <= delayedSeconds) {
            throw new IllegalArgumentException("GPS health thresholds must satisfy 0 < delayed < lost");
        }
        this.delayedSeconds = delayedSeconds;
        this.lostSeconds = lostSeconds;
    }

    @Scheduled(fixedDelayString = "${snowops.tracking.gps-health-check-delay-ms:30000}")
    @Transactional
    @SuppressWarnings("unchecked")
    public void updateHealth() {
        Instant delayed = Instant.now().minus(delayedSeconds, ChronoUnit.SECONDS);
        Instant lost = Instant.now().minus(lostSeconds, ChronoUnit.SECONDS);
        List<UUID> newlyLost = entityManager.createNativeQuery("""
                SELECT id FROM work_sessions
                WHERE status IN ('ACTIVE','PAUSED') AND gps_health_status <> 'LOST'
                  AND (last_gps_received_at IS NULL OR last_gps_received_at < :lost)
                """).setParameter("lost", lost).getResultList();
        entityManager.createNativeQuery("""
                UPDATE work_sessions SET gps_health_status = CASE
                    WHEN last_gps_received_at IS NULL OR last_gps_received_at < :lost THEN 'LOST'
                    WHEN last_gps_received_at < :delayed THEN 'DELAYED' ELSE 'OK' END
                WHERE status IN ('ACTIVE','PAUSED')
                """).setParameter("lost", lost).setParameter("delayed", delayed).executeUpdate();
        newlyLost.forEach(id -> auditService.workSession(
            entityManager.find(com.snowops.model.WorkSession.class, id), AuditEventType.GPS_HEALTH_LOST,
            "system", "SYSTEM", "GPS не поступает более " + lostSeconds + " секунд."));
    }
}
