package com.snowops.service;

import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.Contractor;
import com.snowops.model.ContractorRate;
import com.snowops.model.SeasonBudget;
import com.snowops.model.Settlement;
import com.snowops.web.OperationApiModels.ContractorRateRequest;
import com.snowops.web.OperationApiModels.ContractorRateView;
import com.snowops.web.OperationApiModels.SeasonBudgetRequest;
import com.snowops.web.OperationApiModels.SeasonBudgetView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OperationCatalogService {
    private final OperationsRepository operations;
    private final SnowOpsRepository repository;
    private final OperationViewMapper views;

    public OperationCatalogService(OperationsRepository operations,
                                   SnowOpsRepository repository,
                                   OperationViewMapper views) {
        this.operations = operations;
        this.repository = repository;
        this.views = views;
    }

    @Transactional
    public ContractorRateView createRate(ContractorRateRequest request) {
        Contractor contractor = repository.require(Contractor.class, request.contractorId());
        Settlement settlement = request.settlementId() == null ? null
            : repository.require(Settlement.class, request.settlementId());
        if (settlement != null
            && !settlement.getOrganization().getId().equals(contractor.getOrganization().getId())) {
            throw DomainException.badRequest("CONTRACTOR_SETTLEMENT_MISMATCH",
                "Подрядчик и посёлок относятся к разным организациям.");
        }
        if (request.validTo() != null && !request.validTo().isAfter(request.validFrom())) {
            throw DomainException.badRequest("RATE_PERIOD_INVALID", "Дата окончания тарифа должна быть позже даты начала.");
        }
        validateRateAmounts(request);
        if (operations.hasOverlappingRate(contractor.getId(), settlement == null ? null : settlement.getId(),
            request.validFrom(), request.validTo())) {
            throw DomainException.conflict("CONTRACTOR_RATE_PERIOD_OVERLAP",
                "Активный тариф с таким уровнем применимости уже действует в указанном периоде.");
        }
        ContractorRate rate = new ContractorRate();
        rate.setContractor(contractor);
        rate.setSettlement(settlement);
        rate.setValidFrom(request.validFrom());
        rate.setValidTo(request.validTo());
        rate.setBillingMode(request.billingMode());
        rate.setHourlyRateKopecks(MoneySupport.rublesToKopecks(request.hourlyRateRub()));
        rate.setFixedFeeKopecks(MoneySupport.rublesToKopecks(request.fixedFeeRub()));
        rate.setMinBillableMinutes(request.minBillableMinutes());
        rate.setRoundingMinutes(request.roundingMinutes());
        rate.setNightRateMultiplierBps(request.nightRateMultiplierBps());
        try {
            rate.setNightStartsAt(LocalTime.parse(request.nightStartsAt()));
            rate.setNightEndsAt(LocalTime.parse(request.nightEndsAt()));
        } catch (RuntimeException exception) {
            throw DomainException.badRequest("NIGHT_RATE_TIME_INVALID", "Ночное окно задаётся в формате HH:mm.");
        }
        operations.save(rate);
        operations.flush();
        return views.rate(rate);
    }

    @Transactional(readOnly = true)
    public List<ContractorRateView> rates(UUID contractorId) {
        repository.require(Contractor.class, contractorId);
        return operations.rates(contractorId).stream().map(views::rate).toList();
    }

    @Transactional
    public SeasonBudgetView createBudget(SeasonBudgetRequest request) {
        Settlement settlement = repository.requireSettlementForUpdate(request.settlementId());
        if (request.seasonEnd().isBefore(request.seasonStart())) {
            throw DomainException.badRequest("SEASON_PERIOD_INVALID", "Конец сезона не может быть раньше начала.");
        }
        if (operations.hasOverlappingSeasonBudget(settlement.getId(), request.seasonStart(), request.seasonEnd())) {
            throw DomainException.conflict("SEASON_BUDGET_PERIOD_OVERLAP",
                "Для посёлка уже существует сезонный бюджет с пересекающимся периодом.");
        }
        SeasonBudget budget = new SeasonBudget();
        budget.setSettlement(settlement);
        budget.setSeasonStart(request.seasonStart());
        budget.setSeasonEnd(request.seasonEnd());
        budget.setBudgetKopecks(MoneySupport.rublesToKopecks(request.budgetRub()));
        budget.setWarningThresholdPercent(request.warningThresholdPercent() == null ? 80 : request.warningThresholdPercent());
        operations.save(budget);
        operations.flush();
        return views.budget(budget);
    }

    @Transactional(readOnly = true)
    public List<SeasonBudgetView> budgets(UUID settlementId) {
        repository.require(Settlement.class, settlementId);
        Map<UUID, Long> spentByBudget = operations.approvedSpentByBudget(settlementId);
        return operations.seasonBudgets(settlementId).stream()
            .map(budget -> views.budget(budget, spentByBudget.getOrDefault(budget.getId(), 0L)))
            .toList();
    }

    private void validateRateAmounts(ContractorRateRequest request) {
        boolean hourlyRequired = request.billingMode() == BillingMode.HOURLY
            || request.billingMode() == BillingMode.HOURLY_WITH_FIXED_FEE;
        boolean fixedRequired = request.billingMode() == BillingMode.FIXED
            || request.billingMode() == BillingMode.HOURLY_WITH_FIXED_FEE;
        if (hourlyRequired && request.hourlyRateRub() <= 0) {
            throw DomainException.badRequest("HOURLY_RATE_REQUIRED",
                "Для выбранного режима укажите положительную часовую ставку.");
        }
        if (fixedRequired && request.fixedFeeRub() <= 0) {
            throw DomainException.badRequest("FIXED_FEE_REQUIRED",
                "Для выбранного режима укажите положительную фиксированную сумму.");
        }
        if (request.roundingMinutes() < 0 || request.roundingMinutes() > 1440
            || request.minBillableMinutes() < 0 || request.minBillableMinutes() > 10080) {
            throw DomainException.badRequest("RATE_LIMITS_INVALID",
                "Округление должно быть от 0 до суток, а минимальное оплачиваемое время — от 0 до недели.");
        }
    }
}
