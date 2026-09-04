package com.snowops.web;

import com.snowops.common.DomainEnums.NotificationStatus;
import com.snowops.common.ListLimits;
import com.snowops.security.AccessControlService;
import com.snowops.service.NotificationSettingsService;
import com.snowops.service.OnboardingService;
import com.snowops.web.OperationalApiModels.NotificationDeliveryView;
import com.snowops.web.OperationalApiModels.NotificationQueueSummaryView;
import com.snowops.web.OperationalApiModels.NotificationTargetRequest;
import com.snowops.web.OperationalApiModels.NotificationTargetView;
import com.snowops.web.OperationalApiModels.OnboardingView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class OperationalSettingsController {
    private final NotificationSettingsService notifications;
    private final OnboardingService onboarding;
    private final AccessControlService access;

    public OperationalSettingsController(NotificationSettingsService notifications, OnboardingService onboarding,
                                         AccessControlService access) {
        this.notifications = notifications;
        this.onboarding = onboarding;
        this.access = access;
    }

    @GetMapping("/settlements/{settlementId}/onboarding")
    public OnboardingView onboarding(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return onboarding.get(settlementId);
    }

    @GetMapping("/settlements/{settlementId}/notification-targets")
    public List<NotificationTargetView> targets(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return notifications.list(settlementId);
    }

    @PostMapping("/settlements/{settlementId}/notification-targets")
    @ResponseStatus(HttpStatus.CREATED)
    public NotificationTargetView createTarget(@PathVariable UUID settlementId,
                                               @Valid @RequestBody NotificationTargetRequest request,
                                               Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return notifications.create(settlementId, request, authentication.getName());
    }

    @PutMapping("/notification-targets/{id}")
    public NotificationTargetView updateTarget(@PathVariable UUID id,
                                               @Valid @RequestBody NotificationTargetRequest request,
                                               Authentication authentication) {
        access.requireCanManageNotificationTarget(authentication, id);
        return notifications.update(id, request, authentication.getName());
    }

    @DeleteMapping("/notification-targets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disableTarget(@PathVariable UUID id, @RequestParam long expectedVersion,
                              Authentication authentication) {
        access.requireCanManageNotificationTarget(authentication, id);
        notifications.disable(id, expectedVersion, authentication.getName());
    }

    @GetMapping("/settlements/{settlementId}/notification-deliveries/summary")
    public NotificationQueueSummaryView deliverySummary(@PathVariable UUID settlementId,
                                                        Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return notifications.deliverySummary(settlementId);
    }

    @GetMapping("/settlements/{settlementId}/notification-deliveries")
    public List<NotificationDeliveryView> deliveries(@PathVariable UUID settlementId,
                                                     @RequestParam(required = false) NotificationStatus status,
                                                     @RequestParam(required = false) Integer limit,
                                                     Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return notifications.deliveries(settlementId, status, ListLimits.resolve(limit, 100, 500));
    }

    @PostMapping("/settlements/{settlementId}/notification-deliveries/{deliveryId}/retry")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retryDelivery(@PathVariable UUID settlementId, @PathVariable UUID deliveryId,
                              Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        notifications.retry(settlementId, deliveryId, authentication.getName());
    }
}
