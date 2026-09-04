package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.SeasonBudget;
import com.snowops.model.Settlement;
import com.snowops.model.WeatherEvent;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;
import com.snowops.web.OperationApiModels.ContractorClaimRequest;
import com.snowops.web.OperationApiModels.ContractorRateRequest;
import com.snowops.web.OperationApiModels.ContractorRateView;
import com.snowops.web.OperationApiModels.FinancialDisputeRequest;
import com.snowops.web.OperationApiModels.FinancialDisputeResolveRequest;
import com.snowops.web.OperationApiModels.FinancialDisputeView;
import com.snowops.web.OperationApiModels.IncidentRequest;
import com.snowops.web.OperationApiModels.IncidentResolveRequest;
import com.snowops.web.OperationApiModels.IncidentView;
import com.snowops.web.OperationApiModels.MaterialRequest;
import com.snowops.web.OperationApiModels.MaterialView;
import com.snowops.web.OperationApiModels.SeasonBudgetRequest;
import com.snowops.web.OperationApiModels.SeasonBudgetView;
import com.snowops.web.OperationApiModels.WorkOperationRequest;
import com.snowops.web.OperationApiModels.WorkOperationView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Stable application facade used by the operations controller.
 * Domain-specific mutation logic lives in focused collaborators so operation
 * queries, catalog configuration, field resources and financial decisions can
 * evolve independently without widening one transactional god-service.
 */
@Service
public class OperationsService {
    private final OperationsRepository operations;
    private final SnowOpsRepository repository;
    private final AuditService audit;
    private final NotificationService notifications;
    private final OperationCatalogService catalog;
    private final OperationResourceService resources;
    private final OperationFinanceService finance;
    private final OperationViewMapper views;

    @Autowired
    public OperationsService(OperationsRepository operations,
                             SnowOpsRepository repository,
                             AuditService audit,
                             NotificationService notifications,
                             OperationCatalogService catalog,
                             OperationResourceService resources,
                             OperationFinanceService finance,
                             OperationViewMapper views) {
        this.operations = operations;
        this.repository = repository;
        this.audit = audit;
        this.notifications = notifications;
        this.catalog = catalog;
        this.resources = resources;
        this.finance = finance;
        this.views = views;
    }

    /** Test/backward-compatible assembly retained while focused service tests migrate to direct collaborators. */
    OperationsService(OperationsRepository operations,
                      SnowOpsRepository repository,
                      com.snowops.data.WorkResultRepository results,
                      AuditService audit,
                      NotificationService notifications,
                      ReportService reportService,
                      DriverLinkService driverLinkService,
                      DriverWebSessionService driverWebSessionService,
                      CoverageFinalizationService coverageFinalizationService,
                      FinancialDecisionService financialDecisionService,
                      WorkSessionStateMachine stateMachine,
                      OperationLifecycleService operationLifecycleService) {
        this.operations = operations;
        this.repository = repository;
        this.audit = audit;
        this.notifications = notifications;
        this.views = new OperationViewMapper(operations);
        this.catalog = new OperationCatalogService(operations, repository, views);
        this.resources = new OperationResourceService(operations, repository, audit, notifications,
            operationLifecycleService, views);
        this.finance = new OperationFinanceService(operations, repository, results, audit, reportService,
            coverageFinalizationService, financialDecisionService, operationLifecycleService, views);
    }

    @Transactional
    public WorkOperationView create(WorkOperationRequest request, String username) {
        if (request.responseSlaMinutes() != null
            && (request.responseSlaMinutes() < 0 || request.responseSlaMinutes() > 10080)) {
            throw DomainException.badRequest("RESPONSE_SLA_INVALID",
                "SLA реакции должно быть в диапазоне от 0 до 10080 минут.");
        }
        Settlement settlement = repository.requireSettlementForUpdate(request.settlementId());
        WorkOperation operation = new WorkOperation();
        operation.setSettlement(settlement);
        operation.setWeatherEvent(request.weatherEventId() == null ? null
            : repository.require(WeatherEvent.class, request.weatherEventId()));
        if (operation.getWeatherEvent() != null
            && !operation.getWeatherEvent().getSettlement().getId().equals(settlement.getId())) {
            throw DomainException.badRequest("WEATHER_EVENT_SETTLEMENT_MISMATCH",
                "Погодное событие относится к другому посёлку.");
        }
        operation.setSeasonBudget(request.seasonBudgetId() == null
            ? operations.activeSeasonBudgetForUpdate(settlement.getId()).orElseThrow(() ->
                DomainException.conflict("ACTIVE_SEASON_REQUIRED",
                    "Перед созданием операции активируйте сезон посёлка."))
            : operations.requireSeasonBudgetForUpdate(request.seasonBudgetId()));
        if (!operation.getSeasonBudget().getSettlement().getId().equals(settlement.getId())) {
            throw DomainException.badRequest("SEASON_BUDGET_SETTLEMENT_MISMATCH",
                "Сезонный бюджет относится к другому посёлку.");
        }
        SeasonRules.requireActiveForNewOperation(operation.getSeasonBudget());
        operation.setReason(request.reason().trim());
        operation.setResponseSlaMinutes(request.responseSlaMinutes());
        operation.setPlannedBudgetKopecks(request.plannedBudgetRub() == null ? null
            : MoneySupport.rublesToKopecks(request.plannedBudgetRub()));
        operation.setCreatedByUsername(actor(username));
        operations.save(operation);
        audit.settlement(settlement, AuditEventType.OPERATION_CREATED, actor(username), "ADMIN",
            "Создана операция уборки: " + operation.getReason());
        operations.flush();
        notifications.queue(operation, "OPERATION_CREATED",
            "Создана операция уборки в «" + settlement.getName() + "»: " + operation.getReason());
        return views.operation(operation);
    }

    @Transactional(readOnly = true)
    public List<WorkOperationView> list(UUID settlementId) {
        return list(settlementId, 100);
    }

    @Transactional(readOnly = true)
    public List<WorkOperationView> list(UUID settlementId, int limit) {
        repository.require(Settlement.class, settlementId);
        List<WorkOperation> selected = operations.operations(settlementId, limit);
        var selectedIds = selected.stream().map(WorkOperation::getId).collect(Collectors.toSet());
        Map<UUID, List<WorkSession>> sessionsByOperation = operations.sessionsForOperations(selectedIds).stream()
            .collect(Collectors.groupingBy(session -> session.getOperation().getId()));
        Map<UUID, OperationsRepository.OperationSummary> summaries = operations.operationSummaries(selectedIds);
        return selected.stream()
            .map(operation -> views.operation(operation,
                sessionsByOperation.getOrDefault(operation.getId(), List.of()),
                summaries.getOrDefault(operation.getId(), OperationsRepository.OperationSummary.empty())))
            .toList();
    }

    @Transactional(readOnly = true)
    public WorkOperationView get(UUID id) {
        return views.operation(operations.requireOperation(id));
    }

    public ContractorRateView createRate(ContractorRateRequest request) {
        return catalog.createRate(request);
    }

    public List<ContractorRateView> rates(UUID contractorId) {
        return catalog.rates(contractorId);
    }

    public SeasonBudgetView createBudget(SeasonBudgetRequest request) {
        return catalog.createBudget(request);
    }

    public List<SeasonBudgetView> budgets(UUID settlementId) {
        return catalog.budgets(settlementId);
    }

    public MaterialView addMaterial(UUID operationId, MaterialRequest request, String username) {
        return resources.addMaterial(operationId, request, username);
    }

    public List<MaterialView> materials(UUID operationId) {
        return resources.materials(operationId);
    }

    public IncidentView addIncident(UUID operationId, IncidentRequest request, String username) {
        return resources.addIncident(operationId, request, username);
    }

    public IncidentView resolveIncident(UUID incidentId, IncidentResolveRequest request, String username) {
        return resources.resolveIncident(incidentId, request, username);
    }

    public List<IncidentView> incidents(UUID operationId) {
        return resources.incidents(operationId);
    }

    public FinancialDisputeView submitClaim(UUID sessionId, ContractorClaimRequest request, String username) {
        return finance.submitClaim(sessionId, request, username);
    }

    public FinancialDisputeView openDispute(UUID sessionId, FinancialDisputeRequest request, String username) {
        return finance.openDispute(sessionId, request, username);
    }

    public List<FinancialDisputeView> disputes(UUID sessionId) {
        return finance.disputes(sessionId);
    }

    public FinancialDisputeView resolveDispute(UUID disputeId, FinancialDisputeResolveRequest request, String username) {
        return finance.resolveDispute(disputeId, request, username);
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "system" : username.trim();
    }
}
