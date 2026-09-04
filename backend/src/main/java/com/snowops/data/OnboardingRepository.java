package com.snowops.data;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.UUID;

@Repository
public class OnboardingRepository {
    @PersistenceContext private EntityManager entityManager;

    public Snapshot snapshot(UUID settlementId, Instant now) {
        Object[] row = (Object[]) entityManager.createNativeQuery("""
            SELECT
              (SELECT count(*) FROM road_segments r
                 WHERE r.settlement_id = :id AND r.winter_active = true),
              (SELECT count(DISTINCT p.id)
                 FROM cleaning_plans p
                 JOIN cleaning_plan_segments ps ON ps.plan_id = p.id
                 JOIN road_segments r ON r.id = ps.road_segment_id
                WHERE p.settlement_id = :id AND p.active = true AND r.winter_active = true),
              (SELECT count(*) FROM contractors c JOIN settlements s ON s.organization_id = c.organization_id
                 WHERE s.id = :id),
              (SELECT count(*) FROM vehicles v WHERE v.settlement_id = :id AND v.active = true),
              (SELECT count(DISTINCT v.id)
                 FROM vehicles v
                 JOIN contractors c ON c.id = v.contractor_id
                 JOIN settlements s ON s.id = :id AND s.organization_id = c.organization_id
                 JOIN contractor_rates cr ON cr.contractor_id = c.id
                WHERE v.settlement_id = :id AND v.active = true
                  AND cr.active = true
                  AND (cr.settlement_id IS NULL OR cr.settlement_id = :id)
                  AND cr.valid_from <= :now AND (cr.valid_to IS NULL OR cr.valid_to > :now)),
              (SELECT count(*) FROM season_budgets b WHERE b.settlement_id = :id AND b.status = 'ACTIVE'),
              (SELECT count(DISTINCT w.id)
                 FROM work_sessions w
                WHERE w.settlement_id = :id
                  AND w.session_mode = 'TEST'
                  AND w.status IN ('REVIEWED','PUBLISHED')
                  AND w.driver_sync_confirmed_at IS NOT NULL
                  AND EXISTS (SELECT 1 FROM gps_points gp
                               WHERE gp.work_session_id = w.id AND gp.quality_status = 'ACCEPTED')
                  AND EXISTS (SELECT 1 FROM work_session_road_scope scope
                               WHERE scope.work_session_id = w.id)
                  AND EXISTS (SELECT 1 FROM segment_coverages coverage
                               WHERE coverage.work_session_id = w.id
                                 AND COALESCE(coverage.automatic_coverage_percent, coverage.coverage_percent, 0) > 0)
                  AND NOT EXISTS (SELECT 1 FROM recovery_packages recovery
                                  WHERE recovery.work_session_id = w.id AND recovery.status = 'QUARANTINED')),
              (SELECT count(*) FROM settlement_notification_targets n
                 WHERE n.settlement_id = :id AND n.enabled = true),
              (SELECT count(*) FROM recovery_packages p
                 WHERE p.settlement_id = :id AND p.status = 'QUARANTINED')
            """).setParameter("id", settlementId).setParameter("now", now).getSingleResult();
        return new Snapshot(number(row[0]), number(row[1]), number(row[2]), number(row[3]), number(row[4]),
            number(row[5]), number(row[6]), number(row[7]), number(row[8]));
    }

    private long number(Object value) { return value == null ? 0 : ((Number) value).longValue(); }

    public record Snapshot(long winterRoads, long usableActivePlans, long contractors, long activeVehicles,
                           long compatibleVehicleRateChains, long activeSeasons, long verifiedTestSessions,
                           long notificationTargets, long quarantinedRecoveryPackages) {
    }
}
