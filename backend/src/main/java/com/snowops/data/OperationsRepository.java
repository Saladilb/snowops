package com.snowops.data;

import com.snowops.common.DomainException;
import com.snowops.common.DomainEnums.FinancialDisputeStatus;
import com.snowops.common.DomainEnums.IncidentStatus;
import com.snowops.model.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.UUID;

@Repository
public class OperationsRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public <T> T save(T value) {
        entityManager.persist(value);
        return value;
    }

    public void flush() {
        entityManager.flush();
    }

    public WorkOperation requireOperation(UUID id) {
        WorkOperation value = entityManager.find(WorkOperation.class, id);
        if (value == null) throw DomainException.notFound("WORK_OPERATION_NOT_FOUND", "Операция уборки не найдена.");
        return value;
    }

    public WorkOperation requireOperationForUpdate(UUID id) {
        WorkOperation value = entityManager.find(WorkOperation.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) throw DomainException.notFound("WORK_OPERATION_NOT_FOUND", "Операция уборки не найдена.");
        return value;
    }

    public List<WorkOperation> operations(UUID settlementId) {
        return operations(settlementId, 250);
    }

    public List<WorkOperation> operations(UUID settlementId, int limit) {
        return entityManager.createQuery(
                "select o from WorkOperation o where o.settlement.id = :settlementId order by o.createdAt desc",
                WorkOperation.class)
            .setParameter("settlementId", settlementId)
            .setMaxResults(limit)
            .getResultList();
    }

    public long financialAdjustmentExposure(UUID operationId, UUID excludedCostId) {
        Number value = (Number) entityManager.createNativeQuery("""
                SELECT COALESCE(sum(abs(cost.approval_delta_kopecks)), 0)
                FROM cost_calculations cost
                JOIN work_sessions session ON session.id = cost.work_session_id
                WHERE session.operation_id = :operationId
                  AND cost.id <> :excludedCostId
                  AND cost.approval_delta_kopecks IS NOT NULL
                  AND (cost.approval_status = 'ADJUSTED'
                    OR (cost.approval_status = 'PENDING_REVIEW' AND cost.second_approval_required = true))
                """)
            .setParameter("operationId", operationId).setParameter("excludedCostId", excludedCostId)
            .getSingleResult();
        return value == null ? 0L : value.longValue();
    }

    public List<WorkSession> sessions(UUID operationId) {
        return entityManager.createQuery(
                "select w from WorkSession w where w.operation.id = :operationId order by w.createdAt",
                WorkSession.class)
            .setParameter("operationId", operationId)
            .getResultList();
    }

    public List<WorkSession> sessionsForWorkspace(UUID operationId) {
        return entityManager.createQuery("""
                select distinct w from WorkSession w
                left join fetch w.vehicle
                left join fetch w.contractor
                left join fetch w.correctiveParentSession
                where w.operation.id = :operationId
                order by w.createdAt
                """, WorkSession.class)
            .setParameter("operationId", operationId)
            .getResultList();
    }

    public long unresolvedCorrectiveChildCount(UUID parentSessionId) {
        return entityManager.createQuery("""
                select count(w) from WorkSession w
                where w.correctiveParentSession.id = :parentSessionId
                  and w.status not in (:terminalStatuses)
                """, Long.class)
            .setParameter("parentSessionId", parentSessionId)
            .setParameter("terminalStatuses", List.of(
                com.snowops.common.DomainEnums.WorkSessionStatus.PUBLISHED,
                com.snowops.common.DomainEnums.WorkSessionStatus.CANCELLED))
            .getSingleResult();
    }

    public List<WorkSession> sessionsForOperations(Collection<UUID> operationIds) {
        if (operationIds == null || operationIds.isEmpty()) return List.of();
        return entityManager.createQuery("""
                select w from WorkSession w
                where w.operation.id in :operationIds
                order by w.createdAt
                """, WorkSession.class)
            .setParameter("operationIds", operationIds)
            .getResultList();
    }

    @SuppressWarnings("unchecked")
    public Map<UUID, OperationSummary> operationSummaries(Collection<UUID> operationIds) {
        if (operationIds == null || operationIds.isEmpty()) return Map.of();
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT o.id,
                       COALESCE(sum(c.calculated_amount_kopecks) FILTER (WHERE w.session_mode = 'REAL'), 0) AS calculated,
                       COALESCE(sum(c.approved_amount_kopecks) FILTER (WHERE w.session_mode = 'REAL'), 0) AS approved,
                       COALESCE(sum(CASE
                           WHEN c.approval_status IN ('APPROVED','ADJUSTED') AND c.approved_amount_kopecks IS NOT NULL
                               THEN c.approved_amount_kopecks
                           WHEN c.approval_status = 'REJECTED' THEN 0
                           ELSE c.calculated_amount_kopecks
                       END) FILTER (WHERE w.session_mode = 'REAL'), 0) AS effective_forecast,
                       COALESCE(m.materials, 0) AS materials,
                       COALESCE(m.unpriced_materials, 0) AS unpriced_materials,
                       count(c.id) FILTER (WHERE w.session_mode = 'REAL' AND c.approval_status IN ('APPROVED','ADJUSTED')
                           AND c.approved_amount_kopecks IS NOT NULL) AS approved_sessions,
                       count(c.id) FILTER (WHERE w.session_mode = 'REAL') AS costed_sessions,
                       count(w.id) FILTER (WHERE w.session_mode = 'REAL' AND w.status IN ('ACTIVE', 'PAUSED')) AS active_sessions,
                       count(w.id) FILTER (WHERE w.session_mode = 'REAL' AND w.corrective_parent_session_id IS NOT NULL
                           AND w.status = 'PLANNED') AS planned_corrective_sessions,
                       count(w.id) FILTER (WHERE w.session_mode = 'REAL' AND w.status = 'COMPLETED'
                           AND (w.driver_input_closed_at IS NOT NULL OR w.driver_sync_confirmed_at IS NOT NULL
                               OR (w.driver_input_deadline_at IS NOT NULL AND w.driver_input_deadline_at <= now()))) AS completed_awaiting_review,
                       count(w.id) FILTER (WHERE w.session_mode = 'REAL' AND w.status = 'REVIEWED') AS reviewed_awaiting_publication,
                       count(w.id) FILTER (WHERE w.session_mode = 'REAL' AND w.status = 'COMPLETED'
                           AND w.driver_input_closed_at IS NULL
                           AND w.driver_sync_confirmed_at IS NULL
                           AND (w.driver_input_deadline_at IS NULL OR w.driver_input_deadline_at > now())) AS sessions_awaiting_driver_sync,
                       COALESCE(i.open_incidents, 0) AS open_incidents,
                       COALESCE(d.open_disputes, 0) AS open_disputes
                FROM work_operations o
                LEFT JOIN work_sessions w ON w.operation_id = o.id
                LEFT JOIN cost_calculations c ON c.work_session_id = w.id
                LEFT JOIN LATERAL (
                    SELECT COALESCE(sum(material.total_amount_kopecks), 0) AS materials,
                           count(*) FILTER (WHERE material.total_amount_kopecks IS NULL) AS unpriced_materials
                    FROM operation_materials material
                    LEFT JOIN work_sessions material_session ON material_session.id = material.work_session_id
                    WHERE material.operation_id = o.id
                      AND (material.work_session_id IS NULL OR material_session.session_mode = 'REAL')
                ) m ON true
                LEFT JOIN LATERAL (
                    SELECT count(*) AS open_incidents
                    FROM operation_incidents incident
                    LEFT JOIN work_sessions incident_session ON incident_session.id = incident.work_session_id
                    WHERE incident.operation_id = o.id AND incident.status = 'OPEN'
                      AND (incident.work_session_id IS NULL OR incident_session.session_mode = 'REAL')
                ) i ON true
                LEFT JOIN LATERAL (
                    SELECT count(*) AS open_disputes
                    FROM financial_disputes dispute
                    JOIN work_sessions disputed_session ON disputed_session.id = dispute.work_session_id
                    WHERE disputed_session.operation_id = o.id
                      AND disputed_session.session_mode = 'REAL'
                      AND dispute.status IN ('OPEN', 'PENDING_SECOND_APPROVAL')
                ) d ON true
                WHERE o.id IN (:operationIds)
                GROUP BY o.id, m.materials, m.unpriced_materials, i.open_incidents, d.open_disputes
                """).setParameter("operationIds", operationIds).getResultList();
        return rows.stream().collect(Collectors.toMap(row -> (UUID) row[0], row -> new OperationSummary(
            ((Number) row[1]).longValue(), ((Number) row[2]).longValue(), ((Number) row[3]).longValue(),
            ((Number) row[4]).longValue(), ((Number) row[5]).intValue(), ((Number) row[6]).intValue(),
            ((Number) row[7]).intValue(), ((Number) row[8]).intValue(), ((Number) row[9]).intValue(),
            ((Number) row[10]).intValue(), ((Number) row[11]).intValue(), ((Number) row[12]).intValue(),
            ((Number) row[13]).intValue(), ((Number) row[14]).intValue())));
    }

    public OperationSummary operationSummary(UUID operationId) {
        return operationSummaries(List.of(operationId)).getOrDefault(operationId, OperationSummary.empty());
    }

    public List<OperationMaterial> materials(UUID operationId) {
        return entityManager.createQuery(
                "select m from OperationMaterial m where m.operation.id = :operationId order by m.createdAt",
                OperationMaterial.class)
            .setParameter("operationId", operationId)
            .getResultList();
    }

    public List<OperationIncident> incidents(UUID operationId) {
        return entityManager.createQuery(
                "select i from OperationIncident i where i.operation.id = :operationId order by i.occurredAt desc",
                OperationIncident.class)
            .setParameter("operationId", operationId)
            .getResultList();
    }

    public long openIncidentCount(UUID operationId) {
        return entityManager.createQuery(
                "select count(i) from OperationIncident i where i.operation.id = :operationId and i.status = :status",
                Long.class)
            .setParameter("operationId", operationId)
            .setParameter("status", IncidentStatus.OPEN)
            .getSingleResult();
    }

    public long finalizedPublicReportCount(UUID operationId) {
        Number count = (Number) entityManager.createNativeQuery("""
                SELECT count(DISTINCT w.id)
                FROM work_sessions w
                JOIN reports r ON r.work_session_id = w.id
                WHERE w.operation_id = :operationId
                  AND w.status = 'PUBLISHED'
                  AND r.type = 'PUBLIC'
                  AND r.status IN ('PUBLISHED', 'ARCHIVED')
                  AND r.replaced_by_report_id IS NULL
                  AND r.revoked_at IS NULL
                """).setParameter("operationId", operationId).getSingleResult();
        return count.longValue();
    }

    public OperationIncident requireIncidentForUpdate(UUID id) {
        OperationIncident value = entityManager.find(OperationIncident.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) throw DomainException.notFound("OPERATION_INCIDENT_NOT_FOUND", "Инцидент не найден.");
        return value;
    }


    public boolean hasOverlappingRate(UUID contractorId, UUID settlementId, Instant validFrom, Instant validTo) {
        Number count = (Number) entityManager.createNativeQuery("""
                SELECT count(*)
                FROM contractor_rates r
                WHERE r.contractor_id = :contractorId
                  AND r.active = true
                  AND COALESCE(r.settlement_id, '00000000-0000-0000-0000-000000000000'::uuid)
                      = COALESCE(CAST(:settlementId AS uuid), '00000000-0000-0000-0000-000000000000'::uuid)
                  AND tstzrange(r.valid_from, COALESCE(r.valid_to, 'infinity'::timestamptz), '[)')
                      && tstzrange(CAST(:validFrom AS timestamptz), COALESCE(CAST(:validTo AS timestamptz), 'infinity'::timestamptz), '[)')
                """).setParameter("contractorId", contractorId).setParameter("settlementId", settlementId)
            .setParameter("validFrom", validFrom).setParameter("validTo", validTo).getSingleResult();
        return count.longValue() > 0;
    }

    public Optional<ContractorRate> activeRate(UUID contractorId, UUID settlementId, Instant at) {
        return entityManager.createQuery("""
                select r from ContractorRate r
                where r.contractor.id = :contractorId and r.active = true
                  and (r.settlement is null or r.settlement.id = :settlementId)
                  and r.validFrom <= :at and (r.validTo is null or r.validTo > :at)
                order by case when r.settlement is null then 1 else 0 end, r.validFrom desc
                """, ContractorRate.class)
            .setParameter("contractorId", contractorId)
            .setParameter("settlementId", settlementId)
            .setParameter("at", at)
            .setMaxResults(1)
            .getResultStream().findFirst();
    }

    public List<WorkSessionRoadScope> roadScope(UUID sessionId) {
        return entityManager.createQuery("""
                select s from WorkSessionRoadScope s
                where s.workSession.id = :sessionId
                order by s.planOrder nulls last, s.roadNameSnapshot
                """, WorkSessionRoadScope.class)
            .setParameter("sessionId", sessionId)
            .getResultList();
    }

    public void freezeRoadScope(WorkSession session, List<RoadSegment> roads,
                                List<CleaningPlanSegment> planSegments) {
        if (!roadScope(session.getId()).isEmpty()) return;
        var byRoad = planSegments.stream().collect(java.util.stream.Collectors.toMap(
            item -> item.getRoadSegment().getId(), item -> item, (left, right) -> left));
        for (RoadSegment road : roads) {
            CleaningPlanSegment plan = byRoad.get(road.getId());
            WorkSessionRoadScope scope = new WorkSessionRoadScope();
            scope.setWorkSession(session);
            scope.setRoadSegment(road);
            scope.setRoadNameSnapshot(road.getName());
            scope.setGeometrySnapshot((org.locationtech.jts.geom.LineString) road.getGeometry().copy());
            scope.setLengthSnapshot(road.getLengthMeters());
            scope.setPrioritySnapshot(road.getPriority());
            scope.setWinterActiveSnapshot(road.isWinterActive());
            scope.setPlanOrder(plan == null ? null : plan.getOrderIndex());
            scope.setPlanRequiredSnapshot(plan == null ? null : plan.isRequired());
            scope.setPlanNotesSnapshot(plan == null ? null : plan.getNotes());
            scope.setTargetLevel(plan == null ? null : plan.getTargetLevel());
            entityManager.persist(scope);
        }
    }

    public Optional<FinancialDispute> openDispute(UUID sessionId) {
        return entityManager.createQuery("""
                select d from FinancialDispute d
                where d.workSession.id = :sessionId and d.status in :statuses
                order by d.createdAt desc
                """, FinancialDispute.class)
            .setParameter("sessionId", sessionId)
            .setParameter("statuses", List.of(FinancialDisputeStatus.OPEN, FinancialDisputeStatus.PENDING_SECOND_APPROVAL))
            .setMaxResults(1).getResultStream().findFirst();
    }

    public List<FinancialDispute> disputes(UUID sessionId) {
        return entityManager.createQuery("""
                select d from FinancialDispute d
                where d.workSession.id = :sessionId
                order by d.createdAt desc
                """, FinancialDispute.class)
            .setParameter("sessionId", sessionId).getResultList();
    }

    public List<FinancialDispute> disputesForSessions(Collection<UUID> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) return List.of();
        return entityManager.createQuery("""
                select d from FinancialDispute d
                join fetch d.workSession
                where d.workSession.id in :sessionIds
                order by d.createdAt desc
                """, FinancialDispute.class)
            .setParameter("sessionIds", sessionIds).getResultList();
    }


    public FinancialDispute requireDisputeForUpdate(UUID id) {
        FinancialDispute value = entityManager.find(FinancialDispute.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) throw DomainException.notFound("FINANCIAL_DISPUTE_NOT_FOUND", "Финансовый спор не найден.");
        return value;
    }

    public List<ContractorRate> rates(UUID contractorId) {
        return entityManager.createQuery(
                "select r from ContractorRate r where r.contractor.id = :contractorId order by r.validFrom desc",
                ContractorRate.class)
            .setParameter("contractorId", contractorId).getResultList();
    }

    public boolean hasOverlappingSeasonBudget(UUID settlementId, java.time.LocalDate seasonStart,
                                               java.time.LocalDate seasonEnd) {
        Number count = (Number) entityManager.createNativeQuery("""
                SELECT count(*) FROM season_budgets b
                WHERE b.settlement_id = :settlementId
                  AND daterange(b.season_start, b.season_end, '[]')
                      && daterange(CAST(:seasonStart AS date), CAST(:seasonEnd AS date), '[]')
                """).setParameter("settlementId", settlementId)
            .setParameter("seasonStart", seasonStart).setParameter("seasonEnd", seasonEnd).getSingleResult();
        return count.longValue() > 0;
    }

    public List<SeasonBudget> seasonBudgets(UUID settlementId) {
        return entityManager.createQuery(
                "select b from SeasonBudget b where b.settlement.id = :settlementId order by b.seasonStart desc",
                SeasonBudget.class)
            .setParameter("settlementId", settlementId).getResultList();
    }

    public SeasonBudget requireSeasonBudget(UUID id) {
        SeasonBudget value = entityManager.find(SeasonBudget.class, id);
        if (value == null) throw DomainException.notFound("SEASON_BUDGET_NOT_FOUND", "Сезонный бюджет не найден.");
        return value;
    }

    public SeasonBudget requireSeasonBudgetForUpdate(UUID id) {
        SeasonBudget value = entityManager.find(SeasonBudget.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) throw DomainException.notFound("SEASON_BUDGET_NOT_FOUND", "Сезонный бюджет не найден.");
        return value;
    }

    public Optional<SeasonBudget> activeSeasonBudget(UUID settlementId) {
        return entityManager.createQuery("""
                select b from SeasonBudget b
                where b.settlement.id = :settlementId and b.status = :status
                order by b.seasonStart desc
                """, SeasonBudget.class)
            .setParameter("settlementId", settlementId)
            .setParameter("status", com.snowops.common.DomainEnums.SeasonStatus.ACTIVE)
            .setMaxResults(1)
            .getResultStream().findFirst();
    }

    public Optional<SeasonBudget> activeSeasonBudgetForUpdate(UUID settlementId) {
        return entityManager.createQuery("""
                select b from SeasonBudget b
                where b.settlement.id = :settlementId and b.status = :status
                order by b.seasonStart desc
                """, SeasonBudget.class)
            .setParameter("settlementId", settlementId)
            .setParameter("status", com.snowops.common.DomainEnums.SeasonStatus.ACTIVE)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setMaxResults(1)
            .getResultStream().findFirst();
    }

    public long unfinishedOperationsForSeason(UUID seasonBudgetId) {
        return entityManager.createQuery("""
                select count(o) from WorkOperation o
                where o.seasonBudget.id = :seasonBudgetId
                  and o.status not in :terminalStatuses
                """, Long.class)
            .setParameter("seasonBudgetId", seasonBudgetId)
            .setParameter("terminalStatuses", List.of(
                com.snowops.common.DomainEnums.WorkOperationStatus.PUBLISHED,
                com.snowops.common.DomainEnums.WorkOperationStatus.CANCELLED))
            .getSingleResult();
    }

    public SeasonCloseBlockers seasonCloseBlockers(UUID seasonBudgetId) {
        Object[] row = (Object[]) entityManager.createNativeQuery("""
                SELECT
                    (SELECT count(*) FROM operation_incidents incident
                     JOIN work_operations operation ON operation.id = incident.operation_id
                     WHERE operation.season_budget_id = :seasonBudgetId AND incident.status = 'OPEN'),
                    (SELECT count(*) FROM financial_disputes dispute
                     JOIN work_sessions session ON session.id = dispute.work_session_id
                     JOIN work_operations operation ON operation.id = session.operation_id
                     WHERE operation.season_budget_id = :seasonBudgetId
                       AND dispute.status IN ('OPEN','PENDING_SECOND_APPROVAL')),
                    (SELECT count(*) FROM evidence_media evidence
                     JOIN work_sessions session ON session.id = evidence.work_session_id
                     JOIN work_operations operation ON operation.id = session.operation_id
                     WHERE operation.season_budget_id = :seasonBudgetId AND evidence.status = 'PENDING'),
                    (SELECT count(*) FROM recovery_packages recovery
                     JOIN work_sessions session ON session.id = recovery.work_session_id
                     JOIN work_operations operation ON operation.id = session.operation_id
                     WHERE operation.season_budget_id = :seasonBudgetId AND recovery.status = 'QUARANTINED'),
                    (SELECT count(*) FROM operation_materials material
                     JOIN work_operations operation ON operation.id = material.operation_id
                     WHERE operation.season_budget_id = :seasonBudgetId AND material.total_amount_kopecks IS NULL)
                """).setParameter("seasonBudgetId", seasonBudgetId).getSingleResult();
        return new SeasonCloseBlockers(((Number) row[0]).longValue(), ((Number) row[1]).longValue(),
            ((Number) row[2]).longValue(), ((Number) row[3]).longValue(), ((Number) row[4]).longValue());
    }

    public record SeasonCloseBlockers(long openIncidents, long openFinancialDisputes,
                                      long pendingEvidence, long quarantinedRecovery, long unpricedMaterials) {
        public boolean any() {
            return openIncidents > 0 || openFinancialDisputes > 0 || pendingEvidence > 0
                || quarantinedRecovery > 0 || unpricedMaterials > 0;
        }

        public String describe() {
            return "инциденты=" + openIncidents + ", финансовые споры=" + openFinancialDisputes
                + ", evidence на проверке=" + pendingEvidence + ", recovery в карантине=" + quarantinedRecovery
                + ", материалы без стоимости=" + unpricedMaterials;
        }
    }

    public long adjustmentTotalForBudget(UUID budgetId) {
        Number result = (Number) entityManager.createNativeQuery("""
                SELECT COALESCE(sum(amount_kopecks), 0)
                FROM season_adjustments WHERE season_budget_id = :budgetId
                """).setParameter("budgetId", budgetId).getSingleResult();
        return result.longValue();
    }

    public long approvedSpentForBudget(UUID budgetId) {
        Number result = (Number) entityManager.createNativeQuery("""
                SELECT
                    COALESCE((
                        SELECT sum(c.approved_amount_kopecks)
                        FROM work_operations o
                        JOIN work_sessions w ON w.operation_id = o.id
                        JOIN cost_calculations c ON c.work_session_id = w.id
                        WHERE o.season_budget_id = :budgetId
                          AND w.session_mode = 'REAL'
                          AND c.approval_status IN ('APPROVED','ADJUSTED')
                    ), 0)
                    + COALESCE((
                        SELECT sum(material.total_amount_kopecks)
                        FROM work_operations o
                        JOIN operation_materials material ON material.operation_id = o.id
                        LEFT JOIN work_sessions material_session ON material_session.id = material.work_session_id
                        WHERE o.season_budget_id = :budgetId
                          AND (material.work_session_id IS NULL OR material_session.session_mode = 'REAL')
                    ), 0)
                """).setParameter("budgetId", budgetId).getSingleResult();
        return result.longValue();
    }

    @SuppressWarnings("unchecked")
    public Map<UUID, Long> approvedSpentByBudget(UUID settlementId) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT b.id, COALESCE(work_spend.amount, 0) + COALESCE(material_spend.amount, 0)
                FROM season_budgets b
                LEFT JOIN LATERAL (
                    SELECT sum(c.approved_amount_kopecks) AS amount
                    FROM work_operations o
                    JOIN work_sessions w ON w.operation_id = o.id
                    JOIN cost_calculations c ON c.work_session_id = w.id
                    WHERE o.season_budget_id = b.id
                      AND w.session_mode = 'REAL'
                      AND c.approval_status IN ('APPROVED','ADJUSTED')
                ) work_spend ON true
                LEFT JOIN LATERAL (
                    SELECT sum(material.total_amount_kopecks) AS amount
                    FROM work_operations o
                    JOIN operation_materials material ON material.operation_id = o.id
                    LEFT JOIN work_sessions material_session ON material_session.id = material.work_session_id
                    WHERE o.season_budget_id = b.id
                      AND (material.work_session_id IS NULL OR material_session.session_mode = 'REAL')
                ) material_spend ON true
                WHERE b.settlement_id = :settlementId
                """).setParameter("settlementId", settlementId).getResultList();
        return rows.stream().collect(Collectors.toMap(row -> (UUID) row[0], row -> ((Number) row[1]).longValue()));
    }

    public record OperationSummary(long calculatedKopecks, long approvedKopecks, long effectiveForecastKopecks,
                                   long materialKopecks, int unpricedMaterials, int approvedSessions, int costedSessions, int activeSessions,
                                   int plannedCorrectiveSessions, int completedSessionsAwaitingReview,
                                   int reviewedSessionsAwaitingPublication, int sessionsAwaitingDriverSync,
                                   int openIncidents, int openFinancialDisputes) {
        public long totalForecastKopecks() {
            return Math.addExact(effectiveForecastKopecks, materialKopecks);
        }

        public static OperationSummary empty() {
            return new OperationSummary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }
    }
}
