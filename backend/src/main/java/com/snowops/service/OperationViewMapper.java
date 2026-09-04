package com.snowops.service;

import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.MoneySupport;
import com.snowops.data.OperationsRepository;
import com.snowops.model.ContractorRate;
import com.snowops.model.CostCalculation;
import com.snowops.model.FinancialDispute;
import com.snowops.model.OperationIncident;
import com.snowops.model.OperationMaterial;
import com.snowops.model.SeasonBudget;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;
import com.snowops.web.OperationApiModels.ContractorRateView;
import com.snowops.web.OperationApiModels.FinancialDisputeView;
import com.snowops.web.OperationApiModels.IncidentView;
import com.snowops.web.OperationApiModels.MaterialView;
import com.snowops.web.OperationApiModels.SeasonBudgetView;
import com.snowops.web.OperationApiModels.SeasonCloseSnapshotView;
import com.snowops.web.OperationApiModels.WorkOperationView;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

@Component
public class OperationViewMapper {
    private final OperationsRepository operations;

    public OperationViewMapper(OperationsRepository operations) {
        this.operations = operations;
    }

    public WorkOperationView operation(WorkOperation operation) {
        List<WorkSession> sessions = operations.sessions(operation.getId());
        return operation(operation, sessions, operations.operationSummary(operation.getId()));
    }

    public WorkOperationView operation(WorkOperation operation, List<WorkSession> sessions,
                                       OperationsRepository.OperationSummary summary) {
        Long actualResponse = null;
        if (operation.getWeatherEvent() != null && operation.getStartedAt() != null) {
            actualResponse = Math.max(0, Duration.between(
                operation.getWeatherEvent().getStartedAt(), operation.getStartedAt()).toMinutes());
        }
        Boolean breached = actualResponse == null || operation.getResponseSlaMinutes() == null ? null
            : actualResponse > operation.getResponseSlaMinutes();
        return new WorkOperationView(operation.getId(), operation.getSettlement().getId(), operation.getSettlement().getName(),
            operation.getWeatherEvent() == null ? null : operation.getWeatherEvent().getId(), operation.getStatus().name(),
            operation.getReason(), operation.getStartedAt(), operation.getEndedAt(), operation.getResponseSlaMinutes(),
            actualResponse, breached, MoneySupport.kopecksToRubles(operation.getPlannedBudgetKopecks()),
            MoneySupport.kopecksToRubles(summary.calculatedKopecks()), MoneySupport.kopecksToRubles(summary.approvedKopecks()),
            MoneySupport.kopecksToRubles(summary.effectiveForecastKopecks()),
            MoneySupport.kopecksToRubles(summary.materialKopecks()), MoneySupport.kopecksToRubles(summary.totalForecastKopecks()),
            summary.unpricedMaterials(), summary.approvedSessions(), summary.costedSessions(),
            sessions.stream().map(WorkSession::getId).toList(), summary.activeSessions(), summary.plannedCorrectiveSessions(),
            summary.completedSessionsAwaitingReview(), summary.reviewedSessionsAwaitingPublication(),
            summary.sessionsAwaitingDriverSync(), summary.openIncidents(), summary.openFinancialDisputes(),
            operation.getCreatedAt(), operation.getVersion());
    }

    public ContractorRateView rate(ContractorRate rate) {
        return new ContractorRateView(rate.getId(), rate.getContractor().getId(),
            rate.getSettlement() == null ? null : rate.getSettlement().getId(), rate.getValidFrom(), rate.getValidTo(),
            rate.getBillingMode(), MoneySupport.kopecksToRubles(rate.getHourlyRateKopecks()),
            MoneySupport.kopecksToRubles(rate.getFixedFeeKopecks()), rate.getMinBillableMinutes(), rate.getRoundingMinutes(),
            rate.getNightRateMultiplierBps(), rate.getNightStartsAt().toString(), rate.getNightEndsAt().toString(),
            rate.isActive(), rate.getVersion());
    }

    public SeasonBudgetView budget(SeasonBudget budget) {
        return budget(budget, operations.approvedSpentForBudget(budget.getId()));
    }

    public SeasonBudgetView budget(SeasonBudget budget, long spent) {
        long baseSpent = budget.getStatus() == com.snowops.common.DomainEnums.SeasonStatus.CLOSED
            && budget.getCloseTotalOperationSpendKopecks() != null
            ? budget.getCloseTotalOperationSpendKopecks() : spent;
        long adjustmentTotal = operations.adjustmentTotalForBudget(budget.getId());
        long effectiveSpent = Math.addExact(baseSpent, adjustmentTotal);
        return new SeasonBudgetView(budget.getId(), budget.getSettlement().getId(), budget.getSeasonStart(), budget.getSeasonEnd(),
            MoneySupport.kopecksToRubles(budget.getBudgetKopecks()), MoneySupport.kopecksToRubles(baseSpent),
            MoneySupport.kopecksToRubles(adjustmentTotal), MoneySupport.kopecksToRubles(effectiveSpent),
            MoneySupport.kopecksToRubles(budget.getBudgetKopecks() - effectiveSpent), budget.getWarningThresholdPercent(),
            budget.getStatus(), budget.getActivatedAt(), budget.getActivatedBy(), budget.getClosedAt(), budget.getClosedBy(),
            budget.getCloseReason(), closeSnapshot(budget),
            budget.getCopiedFrom() == null ? null : budget.getCopiedFrom().getId(), budget.getVersion());
    }

    private SeasonCloseSnapshotView closeSnapshot(SeasonBudget budget) {
        if (budget.getCloseSnapshotAt() == null) return null;
        return new SeasonCloseSnapshotView(budget.getCloseSnapshotAt(), budget.getCloseSnapshotSource(),
            value(budget.getClosePublishedSessions()),
            value(budget.getCloseCompletedOperations()), value(budget.getCloseTotalBillableMinutes()),
            MoneySupport.kopecksToRubles(value(budget.getCloseTotalCalculatedAmountKopecks())),
            MoneySupport.kopecksToRubles(value(budget.getCloseTotalApprovedAmountKopecks())),
            MoneySupport.kopecksToRubles(value(budget.getCloseTotalMaterialAmountKopecks())),
            MoneySupport.kopecksToRubles(value(budget.getCloseTotalOperationSpendKopecks())),
            decimal(budget.getClosePriorityCoveragePercent()), decimal(budget.getCloseResidentialCoveragePercent()),
            value(budget.getCloseIncidentCount()), budget.getCloseHomesCount(), budget.getCloseFirstPublishedAt(), budget.getCloseLastPublishedAt());
    }

    private int value(Integer value) { return value == null ? 0 : value; }
    private long value(Long value) { return value == null ? 0L : value; }
    private double decimal(Double value) { return value == null ? 0.0 : value; }

    public MaterialView material(OperationMaterial value) {
        return new MaterialView(value.getId(), value.getOperation().getId(),
            value.getWorkSession() == null ? null : value.getWorkSession().getId(), value.getMaterialType(), value.getQuantity(),
            value.getUnit(), MoneySupport.kopecksToRubles(value.getUnitPriceKopecks()),
            MoneySupport.kopecksToRubles(value.getTotalAmountKopecks()), value.getComment(), value.getCreatedBy(),
            value.getCreatedAt(), value.getVersion());
    }

    public IncidentView incident(OperationIncident value) {
        return new IncidentView(value.getId(), value.getOperation().getId(),
            value.getWorkSession() == null ? null : value.getWorkSession().getId(), value.getIncidentType(), value.getStatus().name(),
            value.getDescription(), value.getPosition() == null ? null : value.getPosition().getY(),
            value.getPosition() == null ? null : value.getPosition().getX(), value.getOccurredAt(), value.getResolvedAt(),
            value.getResolution(), value.getCreatedBy(), value.getVersion());
    }

    public FinancialDisputeView dispute(FinancialDispute value, CostCalculation cost) {
        if (value == null) {
            return new FinancialDisputeView(null, cost.getWorkSession().getId(), cost.getClaimStatus().name(),
                MoneySupport.kopecksToRubles(cost.getContractorClaimedAmountKopecks()),
                MoneySupport.kopecksToRubles(cost.getCalculatedAmountKopecks()), null, null, null,
                cost.getContractorClaimedBy(), cost.getContractorClaimedAt(), null, null, 0);
        }
        return new FinancialDisputeView(value.getId(), value.getWorkSession().getId(), value.getStatus().name(),
            MoneySupport.kopecksToRubles(value.getClaimedAmountKopecks()),
            cost == null ? null : MoneySupport.kopecksToRubles(cost.getCalculatedAmountKopecks()),
            MoneySupport.kopecksToRubles(value.getResolvedAmountKopecks()), value.getReason(), value.getResolution(),
            value.getRaisedBy(), value.getCreatedAt(), value.getResolvedBy(), value.getResolvedAt(), value.getVersion());
    }
}
