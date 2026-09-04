package com.snowops.web;

import com.snowops.security.AccessControlService;
import com.snowops.service.IdempotencyService;
import com.snowops.service.SeasonLifecycleService;
import com.snowops.service.SeasonAdjustmentService;
import com.snowops.web.OperationApiModels.SeasonBudgetView;
import com.snowops.web.OperationApiModels.SeasonAdjustmentRequest;
import com.snowops.web.OperationApiModels.SeasonAdjustmentView;
import com.snowops.web.OperationApiModels.SeasonAdjustmentReviewRequest;
import com.snowops.web.OperationApiModels.SeasonCloseRequest;
import com.snowops.web.OperationApiModels.SeasonCopyRequest;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/season-budgets")
public class SeasonController {
    private final SeasonLifecycleService service;
    private final AccessControlService access;
    private final IdempotencyService idempotency;
    private final SeasonAdjustmentService adjustments;

    public SeasonController(SeasonLifecycleService service, AccessControlService access, IdempotencyService idempotency,
                            SeasonAdjustmentService adjustments) {
        this.service = service;
        this.access = access;
        this.idempotency = idempotency;
        this.adjustments = adjustments;
    }

    @PostMapping("/{id}/activate")
    public SeasonBudgetView activate(@PathVariable UUID id, @RequestParam long expectedVersion,
                                     @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                     Authentication authentication) {
        access.requireCanManageSeasonBudget(authentication, id);
        return idempotency.execute(authentication.getName(), "season:activate:" + id, idempotencyKey,
            expectedVersion, SeasonBudgetView.class,
            () -> service.activate(id, expectedVersion, authentication.getName()));
    }

    @PostMapping("/{id}/close")
    public SeasonBudgetView close(@PathVariable UUID id, @Valid @RequestBody SeasonCloseRequest request,
                                  @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                  Authentication authentication) {
        access.requireCanManageSeasonBudget(authentication, id);
        return idempotency.execute(authentication.getName(), "season:close:" + id, idempotencyKey,
            request, SeasonBudgetView.class, () -> service.close(id, request, authentication.getName()));
    }

    @PostMapping("/{id}/copy")
    public SeasonBudgetView copy(@PathVariable UUID id, @Valid @RequestBody SeasonCopyRequest request,
                                 @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                 Authentication authentication) {
        access.requireCanManageSeasonBudget(authentication, id);
        return idempotency.execute(authentication.getName(), "season:copy:" + id, idempotencyKey,
            request, SeasonBudgetView.class, () -> service.copy(id, request, authentication.getName()));
    }


    @GetMapping("/{id}/adjustments")
    public List<SeasonAdjustmentView> adjustments(@PathVariable UUID id, Authentication authentication) {
        access.requireCanManageSeasonBudget(authentication, id);
        return adjustments.list(id);
    }

    @PostMapping("/{id}/adjustments")
    public SeasonAdjustmentView recordAdjustment(@PathVariable UUID id,
                                                  @Valid @RequestBody SeasonAdjustmentRequest request,
                                                  @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                                  Authentication authentication) {
        access.requireCanManageSeasonBudget(authentication, id);
        return idempotency.execute(authentication.getName(), "season:adjustment:" + id, idempotencyKey,
            request, SeasonAdjustmentView.class,
            () -> adjustments.record(id, request, authentication.getName()));
    }

    @PostMapping("/{id}/adjustments/{adjustmentId}/review")
    public SeasonAdjustmentView reviewAdjustment(@PathVariable UUID id, @PathVariable UUID adjustmentId,
                                                  @Valid @RequestBody SeasonAdjustmentReviewRequest request,
                                                  @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                                  Authentication authentication) {
        access.requireCanManageSeasonBudget(authentication, id);
        return idempotency.execute(authentication.getName(), "season:adjustment-review:" + adjustmentId,
            idempotencyKey, request, SeasonAdjustmentView.class,
            () -> adjustments.review(id, adjustmentId, request, authentication.getName()));
    }
}
