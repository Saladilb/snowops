package com.snowops.service;

import com.snowops.common.MoneySupport;
import com.snowops.data.SeasonAdjustmentRepository;
import com.snowops.model.Settlement;
import com.snowops.web.ApiModels.PublicSeasonAdjustment;
import com.snowops.web.ApiModels.PublicSeasonArchiveItem;
import com.snowops.web.ApiModels.PublicSeasonSummary;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

@Service
public class PublicSeasonProjectionService {

    private final SeasonAdjustmentRepository seasonAdjustments;

    public PublicSeasonProjectionService(SeasonAdjustmentRepository seasonAdjustments) {
        this.seasonAdjustments = seasonAdjustments;
    }

    public PublicSeasonSummary summary(Settlement settlement, SeasonAggregateService.Aggregate aggregate) {
        BigDecimal calculated = MoneySupport.kopecksToRubles(aggregate.totalCalculatedAmountKopecks());
        BigDecimal approved = MoneySupport.kopecksToRubles(aggregate.totalApprovedAmountKopecks());
        BigDecimal materials = MoneySupport.kopecksToRubles(aggregate.totalMaterialAmountKopecks());
        BigDecimal baseSpend = MoneySupport.kopecksToRubles(aggregate.totalOperationSpendKopecks());
        BigDecimal adjustmentAmount = MoneySupport.kopecksToRubles(aggregate.adjustmentTotalKopecks());
        BigDecimal totalSpend = MoneySupport.kopecksToRubles(aggregate.effectiveOperationSpendKopecks());
        Integer homes = aggregate.homesCountSnapshot() != null ? aggregate.homesCountSnapshot()
            : aggregate.snapshotSource() == null ? settlement.getHomesCount() : null;
        BigDecimal perHome = homes == null || homes <= 0 ? null
            : totalSpend.divide(BigDecimal.valueOf(homes), 2, RoundingMode.HALF_UP);
        boolean confirmed = !"MIGRATED_UNAVAILABLE".equals(aggregate.snapshotSource());
        return new PublicSeasonSummary(aggregate.seasonBudgetId(), aggregate.seasonStart(), aggregate.seasonEnd(),
            aggregate.snapshotSource(), confirmed, aggregate.homesCountSnapshot(), aggregate.publishedSessions(),
            aggregate.totalBillableMinutes(), calculated, approved, materials, baseSpend, adjustmentAmount,
            totalSpend, perHome, aggregate.firstPublishedAt(), aggregate.lastPublishedAt(),
            adjustments(aggregate.seasonBudgetId()));
    }

    public PublicSeasonArchiveItem archive(Settlement settlement, SeasonAggregateService.Aggregate aggregate) {
        BigDecimal base = MoneySupport.kopecksToRubles(aggregate.totalOperationSpendKopecks());
        BigDecimal adjustment = MoneySupport.kopecksToRubles(aggregate.adjustmentTotalKopecks());
        BigDecimal effective = MoneySupport.kopecksToRubles(aggregate.effectiveOperationSpendKopecks());
        Integer homes = aggregate.homesCountSnapshot() != null ? aggregate.homesCountSnapshot()
            : aggregate.snapshotSource() == null ? settlement.getHomesCount() : null;
        BigDecimal perHome = homes == null || homes <= 0 ? null
            : effective.divide(BigDecimal.valueOf(homes), 2, RoundingMode.HALF_UP);
        return new PublicSeasonArchiveItem(aggregate.seasonBudgetId(), aggregate.seasonStart(), aggregate.seasonEnd(),
            aggregate.snapshotSource(), !"MIGRATED_UNAVAILABLE".equals(aggregate.snapshotSource()),
            aggregate.homesCountSnapshot(), base, adjustment, effective, perHome,
            adjustments(aggregate.seasonBudgetId()));
    }

    private List<PublicSeasonAdjustment> adjustments(UUID seasonBudgetId) {
        if (seasonBudgetId == null) return List.of();
        return seasonAdjustments.listApproved(seasonBudgetId).stream().map(value -> new PublicSeasonAdjustment(
            value.getId(), value.getCategory().name(), MoneySupport.kopecksToRubles(value.getAmountKopecks()),
            value.getPublicExplanation(), null,
            value.getReversesAdjustment() == null ? null : value.getReversesAdjustment().getId(),
            value.getCreatedAt())).toList();
    }
}
