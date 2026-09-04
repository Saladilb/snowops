package com.snowops.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class SeasonAggregateService {
    @PersistenceContext private EntityManager entityManager;
    private final SnowOpsTime time;

    public SeasonAggregateService(SnowOpsTime time) {
        this.time = time;
    }

    @Transactional(readOnly = true)
    public Aggregate current(UUID settlementId) {
        SeasonWindow window = currentWindow(settlementId);
        if (window.closed()) return closedSnapshot(window.seasonBudgetId())
            .orElse(Aggregate.empty(window.seasonBudgetId(), window.start(), window.end()));
        return find(window.seasonBudgetId(), settlementId, window.start(), window.end())
            .orElse(Aggregate.empty(window.seasonBudgetId(), window.start(), window.end()));
    }

    @Transactional
    public Aggregate snapshotForClose(UUID seasonBudgetId, UUID settlementId, LocalDate start, LocalDate end) {
        recalculate(seasonBudgetId, settlementId, start, end);
        return find(seasonBudgetId, settlementId, start, end).orElse(Aggregate.empty(seasonBudgetId, start, end));
    }

    @Transactional
    public void recalculateCurrent(UUID settlementId) {
        SeasonWindow bounds = currentWindow(settlementId);
        if (bounds.seasonBudgetId() == null) return;
        recalculate(bounds.seasonBudgetId(), settlementId, bounds.start(), bounds.end());
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "${snowops.season-aggregates.cron:0 17 2 * * *}")
    @Transactional
    public void recalculateAllCurrent() {
        @SuppressWarnings("unchecked")
        List<UUID> ids = entityManager.createNativeQuery("select id from settlements where public_enabled = true")
            .getResultList();
        ids.forEach(id -> {
            SeasonWindow bounds = currentWindow(id);
            if (!bounds.closed() && bounds.seasonBudgetId() != null) recalculate(bounds.seasonBudgetId(), id, bounds.start(), bounds.end());
        });
    }

    private void recalculate(UUID seasonBudgetId, UUID settlementId, LocalDate start, LocalDate end) {
        entityManager.createNativeQuery("""
            WITH published AS (
                SELECT DISTINCT w.id, w.operation_id, r.published_at,
                       COALESCE(c.billable_minutes,0) billable_minutes,
                       COALESCE(c.calculated_amount_kopecks,0) calculated_amount,
                       COALESCE(c.approved_amount_kopecks,c.calculated_amount_kopecks,0) approved_amount
                FROM work_sessions w
                JOIN work_operations operation ON operation.id = w.operation_id
                JOIN reports r ON r.work_session_id = w.id
                    AND r.type = 'PUBLIC' AND r.status IN ('PUBLISHED','ARCHIVED')
                    AND r.replaced_by_report_id IS NULL AND r.revoked_at IS NULL
                LEFT JOIN cost_calculations c ON c.work_session_id = w.id
                WHERE w.settlement_id = :settlementId
                  AND operation.season_budget_id = :seasonBudgetId
                  AND w.session_mode = 'REAL'
            ), materials AS (
                SELECT COALESCE(sum(m.total_amount_kopecks), 0) amount
                FROM operation_materials m
                JOIN (SELECT DISTINCT operation_id FROM published WHERE operation_id IS NOT NULL) po
                  ON po.operation_id = m.operation_id
                LEFT JOIN work_sessions material_session ON material_session.id = m.work_session_id
                WHERE m.total_amount_kopecks IS NOT NULL
                  AND (m.work_session_id IS NULL OR (
                    material_session.session_mode = 'REAL'
                    AND EXISTS (SELECT 1 FROM published p WHERE p.id = material_session.id)
                  ))
            ), coverage AS (
                SELECT
                    COALESCE(sum(scope.length_snapshot * CASE
                            WHEN cov.manual_override AND cov.final_status = 'COVERED' THEN 100.0
                            WHEN cov.manual_override AND cov.final_status IN ('NOT_COVERED','UNREACHABLE','IGNORED') THEN 0.0
                            ELSE COALESCE(cov.automatic_coverage_percent, cov.coverage_percent, 0.0)
                        END) FILTER (WHERE scope.priority_snapshot IN ('CRITICAL','MAIN'))
                        / NULLIF(sum(scope.length_snapshot)
                        FILTER (WHERE scope.priority_snapshot IN ('CRITICAL','MAIN')),0),0) priority_percent,
                    COALESCE(sum(scope.length_snapshot * CASE
                            WHEN cov.manual_override AND cov.final_status = 'COVERED' THEN 100.0
                            WHEN cov.manual_override AND cov.final_status IN ('NOT_COVERED','UNREACHABLE','IGNORED') THEN 0.0
                            ELSE COALESCE(cov.automatic_coverage_percent, cov.coverage_percent, 0.0)
                        END) FILTER (WHERE scope.priority_snapshot = 'RESIDENTIAL')
                        / NULLIF(sum(scope.length_snapshot)
                        FILTER (WHERE scope.priority_snapshot = 'RESIDENTIAL'),0),0) residential_percent
                FROM published p
                JOIN work_session_road_scope scope ON scope.work_session_id = p.id
                LEFT JOIN segment_coverages cov ON cov.work_session_id = p.id
                    AND cov.road_segment_id = scope.road_segment_id
            ), incidents AS (
                SELECT count(*) count
                FROM operation_incidents i
                JOIN work_operations o ON o.id = i.operation_id
                WHERE o.settlement_id = :settlementId
                  AND o.season_budget_id = :seasonBudgetId
                  AND EXISTS (SELECT 1 FROM published real_published WHERE real_published.operation_id = o.id)
            )
            INSERT INTO season_aggregates(
                settlement_id, season_start, season_end, published_sessions, completed_operations,
                total_billable_minutes, total_calculated_amount_kopecks, total_approved_amount_kopecks,
                total_material_amount_kopecks, total_operation_spend_kopecks,
                priority_coverage_percent, residential_coverage_percent, incident_count,
                first_published_at, last_published_at, last_recalculated_at)
            SELECT :settlementId, cast(:seasonStart as date), cast(:seasonEnd as date), count(p.id),
                   count(distinct p.operation_id), COALESCE(sum(p.billable_minutes),0),
                   COALESCE(sum(p.calculated_amount),0), COALESCE(sum(p.approved_amount),0),
                   m.amount, COALESCE(sum(p.approved_amount),0) + m.amount,
                   least(100, greatest(0, c.priority_percent)), least(100, greatest(0, c.residential_percent)),
                   i.count, min(p.published_at), max(p.published_at), now()
            FROM coverage c CROSS JOIN incidents i CROSS JOIN materials m LEFT JOIN published p ON true
            GROUP BY c.priority_percent, c.residential_percent, i.count, m.amount
            ON CONFLICT (settlement_id, season_start, season_end) DO UPDATE SET
                published_sessions = excluded.published_sessions,
                completed_operations = excluded.completed_operations,
                total_billable_minutes = excluded.total_billable_minutes,
                total_calculated_amount_kopecks = excluded.total_calculated_amount_kopecks,
                total_approved_amount_kopecks = excluded.total_approved_amount_kopecks,
                total_material_amount_kopecks = excluded.total_material_amount_kopecks,
                total_operation_spend_kopecks = excluded.total_operation_spend_kopecks,
                priority_coverage_percent = excluded.priority_coverage_percent,
                residential_coverage_percent = excluded.residential_coverage_percent,
                incident_count = excluded.incident_count,
                first_published_at = excluded.first_published_at,
                last_published_at = excluded.last_published_at,
                last_recalculated_at = now()
            """)
            .setParameter("settlementId", settlementId)
            .setParameter("seasonBudgetId", seasonBudgetId)
            .setParameter("seasonStart", start)
            .setParameter("seasonEnd", end)
            .executeUpdate();
    }

    @SuppressWarnings("unchecked")
    private Optional<Aggregate> find(UUID seasonBudgetId, UUID settlementId, LocalDate start, LocalDate end) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                select published_sessions, completed_operations, total_billable_minutes,
                       total_calculated_amount_kopecks, total_approved_amount_kopecks,
                       total_material_amount_kopecks, total_operation_spend_kopecks,
                       priority_coverage_percent, residential_coverage_percent, incident_count,
                       first_published_at, last_published_at
                from season_aggregates
                where settlement_id = :settlementId and season_start = :seasonStart and season_end = :seasonEnd
                """)
            .setParameter("settlementId", settlementId).setParameter("seasonStart", start).setParameter("seasonEnd", end)
            .getResultList();
        if (rows.isEmpty()) return Optional.empty();
        Object[] row = rows.get(0);
        long totalSpend = number(row[6]).longValue();
        return Optional.of(new Aggregate(seasonBudgetId, start, end, null, null,
            number(row[0]).intValue(), number(row[1]).intValue(), number(row[2]).longValue(),
            number(row[3]).longValue(), number(row[4]).longValue(), number(row[5]).longValue(),
            totalSpend, 0, totalSpend, number(row[7]).doubleValue(), number(row[8]).doubleValue(),
            number(row[9]).intValue(), instant(row[10]), instant(row[11])));
    }

    private Number number(Object value) { return value == null ? 0 : (Number) value; }
    private Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant();
        return null;
    }

    @SuppressWarnings("unchecked")
    private SeasonWindow currentWindow(UUID settlementId) {
        List<Object[]> configured = entityManager.createNativeQuery("""
                SELECT id, season_start, season_end, status
                FROM season_budgets
                WHERE settlement_id = :settlementId AND status IN ('ACTIVE','CLOSED')
                ORDER BY CASE status WHEN 'ACTIVE' THEN 0 ELSE 1 END, season_end DESC, created_at DESC
                LIMIT 1
                """).setParameter("settlementId", settlementId).getResultList();
        if (!configured.isEmpty()) {
            Object[] row = configured.get(0);
            return new SeasonWindow((UUID) row[0], localDate(row[1]), localDate(row[2]), "CLOSED".equals(row[3]));
        }
        LocalDate today = time.today(ZoneOffset.UTC);
        int startYear = today.getMonthValue() >= 7 ? today.getYear() : today.getYear() - 1;
        return new SeasonWindow(null, LocalDate.of(startYear, 7, 1), LocalDate.of(startYear + 1, 6, 30), false);
    }

    @SuppressWarnings("unchecked")
    private Optional<Aggregate> closedSnapshot(UUID seasonBudgetId) {
        if (seasonBudgetId == null) return Optional.empty();
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT budget.id, budget.season_start, budget.season_end, budget.close_snapshot_source, budget.close_homes_count,
                       budget.close_published_sessions, budget.close_completed_operations, budget.close_total_billable_minutes,
                       budget.close_total_calculated_amount_kopecks, budget.close_total_approved_amount_kopecks,
                       budget.close_total_material_amount_kopecks, budget.close_total_operation_spend_kopecks,
                       COALESCE((SELECT sum(adjustment.amount_kopecks) FROM season_adjustments adjustment
                                 WHERE adjustment.season_budget_id = budget.id AND adjustment.status = 'APPROVED'), 0),
                       budget.close_priority_coverage_percent, budget.close_residential_coverage_percent,
                       budget.close_incident_count, budget.close_first_published_at, budget.close_last_published_at
                FROM season_budgets budget
                WHERE budget.id = :id AND budget.status = 'CLOSED' AND budget.close_snapshot_at IS NOT NULL
                """).setParameter("id", seasonBudgetId).getResultList();
        if (rows.isEmpty()) return Optional.empty();
        Object[] row = rows.get(0);
        long baseTotal = number(row[11]).longValue();
        long adjustmentTotal = number(row[12]).longValue();
        return Optional.of(new Aggregate((UUID) row[0], localDate(row[1]), localDate(row[2]), (String) row[3],
            row[4] == null ? null : number(row[4]).intValue(),
            number(row[5]).intValue(), number(row[6]).intValue(), number(row[7]).longValue(),
            number(row[8]).longValue(), number(row[9]).longValue(), number(row[10]).longValue(),
            baseTotal, adjustmentTotal, Math.addExact(baseTotal, adjustmentTotal),
            number(row[13]).doubleValue(), number(row[14]).doubleValue(), number(row[15]).intValue(),
            instant(row[16]), instant(row[17])));
    }

    @Transactional(readOnly = true)
    public List<Aggregate> closedHistory(UUID settlementId, int limit) {
        @SuppressWarnings("unchecked")
        List<UUID> ids = entityManager.createNativeQuery("""
                SELECT id FROM season_budgets
                WHERE settlement_id = :settlementId AND status = 'CLOSED' AND close_snapshot_at IS NOT NULL
                ORDER BY season_end DESC, created_at DESC LIMIT :limit
                """).setParameter("settlementId", settlementId)
            .setParameter("limit", Math.max(1, Math.min(20, limit))).getResultList();
        return ids.stream().map(this::closedSnapshot).flatMap(Optional::stream).toList();
    }

    private LocalDate localDate(Object value) {
        if (value instanceof LocalDate date) return date;
        if (value instanceof java.sql.Date date) return date.toLocalDate();
        throw new IllegalStateException("Unexpected season date value: " + value);
    }

    private record SeasonWindow(UUID seasonBudgetId, LocalDate start, LocalDate end, boolean closed) {}
    public record Aggregate(UUID seasonBudgetId, LocalDate seasonStart, LocalDate seasonEnd,
                            String snapshotSource, Integer homesCountSnapshot,
                            int publishedSessions, int completedOperations, long totalBillableMinutes,
                            long totalCalculatedAmountKopecks, long totalApprovedAmountKopecks,
                            long totalMaterialAmountKopecks, long totalOperationSpendKopecks,
                            long adjustmentTotalKopecks, long effectiveOperationSpendKopecks,
                            double priorityCoveragePercent, double residentialCoveragePercent,
                            int incidentCount, Instant firstPublishedAt, Instant lastPublishedAt) {
        static Aggregate empty(UUID id, LocalDate start, LocalDate end) {
            return new Aggregate(id,start,end,null,null,0,0,0,0,0,0,0,0,0,0,0,0,null,null);
        }
    }
}
