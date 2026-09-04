package com.snowops.web;

import com.snowops.common.ListLimits;
import com.snowops.security.AccessControlService;
import com.snowops.service.OperationsService;
import com.snowops.service.OperationWorkspaceService;
import com.snowops.service.IdempotencyService;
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
import com.snowops.web.OperationApiModels.OperationWorkspaceView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class OperationsController {
    private final OperationsService service;
    private final AccessControlService access;
    private final IdempotencyService idempotency;
    private final OperationWorkspaceService workspace;

    public OperationsController(OperationsService service, AccessControlService access, IdempotencyService idempotency,
                                OperationWorkspaceService workspace) {
        this.service = service;
        this.access = access;
        this.idempotency = idempotency;
        this.workspace = workspace;
    }

    @PostMapping("/operations")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkOperationView create(@Valid @RequestBody WorkOperationRequest request,
                                    @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                    Authentication authentication) {
        access.requireCanManageSettlement(authentication, request.settlementId());
        return idempotency.execute(authentication.getName(), "operation:create:" + request.settlementId(),
            idempotencyKey, request, WorkOperationView.class, () -> service.create(request, authentication.getName()));
    }

    @GetMapping("/settlements/{settlementId}/operations")
    public List<WorkOperationView> list(@PathVariable UUID settlementId,
                                        @RequestParam(required = false) Integer limit,
                                        Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return service.list(settlementId, ListLimits.resolve(limit, 100, 500));
    }

    @GetMapping("/operations/{id}")
    public WorkOperationView get(@PathVariable UUID id, Authentication authentication) {
        access.requireCanViewOperation(authentication, id);
        return service.get(id);
    }

    @GetMapping("/operations/{id}/workspace")
    public OperationWorkspaceView workspace(@PathVariable UUID id, Authentication authentication) {
        access.requireCanViewOperation(authentication, id);
        return workspace.get(id);
    }

    @PostMapping("/contractor-rates")
    @ResponseStatus(HttpStatus.CREATED)
    public ContractorRateView createRate(@Valid @RequestBody ContractorRateRequest request, Authentication authentication) {
        if (request.settlementId() == null) access.requireSystemAdmin(authentication);
        else access.requireCanManageSettlement(authentication, request.settlementId());
        return service.createRate(request);
    }

    @GetMapping("/contractors/{contractorId}/rates")
    public List<ContractorRateView> rates(@PathVariable UUID contractorId, Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return service.rates(contractorId);
    }

    @PostMapping("/season-budgets")
    @ResponseStatus(HttpStatus.CREATED)
    public SeasonBudgetView createBudget(@Valid @RequestBody SeasonBudgetRequest request, Authentication authentication) {
        access.requireCanManageSettlement(authentication, request.settlementId());
        return service.createBudget(request);
    }

    @GetMapping("/settlements/{settlementId}/season-budgets")
    public List<SeasonBudgetView> budgets(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return service.budgets(settlementId);
    }

    @PostMapping("/operations/{operationId}/materials")
    @ResponseStatus(HttpStatus.CREATED)
    public MaterialView addMaterial(@PathVariable UUID operationId,
                                    @Valid @RequestBody MaterialRequest request,
                                    Authentication authentication) {
        access.requireCanManageOperation(authentication, operationId);
        return service.addMaterial(operationId, request, authentication.getName());
    }

    @GetMapping("/operations/{operationId}/materials")
    public List<MaterialView> materials(@PathVariable UUID operationId, Authentication authentication) {
        access.requireCanViewOperation(authentication, operationId);
        return service.materials(operationId);
    }

    @PostMapping("/operations/{operationId}/incidents")
    @ResponseStatus(HttpStatus.CREATED)
    public IncidentView addIncident(@PathVariable UUID operationId,
                                    @Valid @RequestBody IncidentRequest request,
                                    Authentication authentication) {
        access.requireCanManageOperation(authentication, operationId);
        return service.addIncident(operationId, request, authentication.getName());
    }

    @GetMapping("/operations/{operationId}/incidents")
    public List<IncidentView> incidents(@PathVariable UUID operationId, Authentication authentication) {
        access.requireCanViewOperation(authentication, operationId);
        return service.incidents(operationId);
    }

    @PostMapping("/incidents/{incidentId}/resolve")
    public IncidentView resolveIncident(@PathVariable UUID incidentId,
                                        @Valid @RequestBody IncidentResolveRequest request,
                                        @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                        Authentication authentication) {
        access.requireCanManageIncident(authentication, incidentId);
        return idempotency.execute(authentication.getName(), "incident:resolve:" + incidentId, idempotencyKey, request,
            IncidentView.class, () -> service.resolveIncident(incidentId, request, authentication.getName()));
    }

    @PostMapping("/contractor/work-sessions/{sessionId}/claim")
    public FinancialDisputeView submitClaim(@PathVariable UUID sessionId,
                                            @Valid @RequestBody ContractorClaimRequest request,
                                            Authentication authentication) {
        access.requireCanViewContractorWorkSession(authentication, sessionId);
        return service.submitClaim(sessionId, request, authentication.getName());
    }

    @PostMapping("/contractor/work-sessions/{sessionId}/disputes")
    @ResponseStatus(HttpStatus.CREATED)
    public FinancialDisputeView openDispute(@PathVariable UUID sessionId,
                                            @Valid @RequestBody FinancialDisputeRequest request,
                                            Authentication authentication) {
        access.requireCanViewContractorWorkSession(authentication, sessionId);
        return service.openDispute(sessionId, request, authentication.getName());
    }

    @GetMapping("/work-sessions/{sessionId}/financial-disputes")
    public List<FinancialDisputeView> disputes(@PathVariable UUID sessionId, Authentication authentication) {
        access.requireCanViewWorkSession(authentication, sessionId);
        return service.disputes(sessionId);
    }

    @PostMapping("/financial-disputes/{disputeId}/resolve")
    public FinancialDisputeView resolveDispute(@PathVariable UUID disputeId,
                                               @Valid @RequestBody FinancialDisputeResolveRequest request,
                                               @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                               Authentication authentication) {
        access.requireCanManageFinancialDispute(authentication, disputeId);
        return idempotency.execute(authentication.getName(), "financial-dispute:resolve:" + disputeId, idempotencyKey,
            request, FinancialDisputeView.class, () -> service.resolveDispute(disputeId, request, authentication.getName()));
    }
}
