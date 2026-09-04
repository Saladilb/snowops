package com.snowops.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.snowops.security.AccessControlService;
import com.snowops.service.ActivationService;
import com.snowops.service.TelegramPairingService;
import com.snowops.web.ActivationApiModels.ActivationBootstrapRequest;
import com.snowops.web.ActivationApiModels.ActivationStartRequest;
import com.snowops.web.ActivationApiModels.ActivationView;
import com.snowops.web.ActivationApiModels.FirstRunRequest;
import com.snowops.web.ActivationApiModels.TelegramPairingView;
import com.snowops.web.ActivationApiModels.TelegramWebhookResult;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api")
public class ActivationController {
    private final ActivationService activations;
    private final TelegramPairingService telegram;
    private final AccessControlService access;

    public ActivationController(ActivationService activations, TelegramPairingService telegram,
                                AccessControlService access) {
        this.activations = activations;
        this.telegram = telegram;
        this.access = access;
    }

    @GetMapping("/settlements/{settlementId}/activation")
    public ActivationView activation(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return activations.get(settlementId);
    }

    @PostMapping("/settlements/{settlementId}/activation/start")
    public ActivationView start(@PathVariable UUID settlementId,
                                @Valid @RequestBody(required = false) ActivationStartRequest request,
                                Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return activations.start(settlementId, request, authentication.getName());
    }

    @PostMapping("/settlements/{settlementId}/activation/bootstrap")
    public ActivationView bootstrap(@PathVariable UUID settlementId,
                                    @Valid @RequestBody ActivationBootstrapRequest request,
                                    Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return activations.bootstrap(settlementId, request, authentication.getName());
    }

    @PostMapping("/settlements/{settlementId}/activation/first-run")
    public ActivationView firstRun(@PathVariable UUID settlementId,
                                   @Valid @RequestBody FirstRunRequest request,
                                   Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return activations.createFirstRun(settlementId, request, authentication.getName());
    }

    @PostMapping("/settlements/{settlementId}/activation/convert")
    public ActivationView convert(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return activations.convert(settlementId, authentication.getName());
    }



    @PostMapping("/settlements/{settlementId}/activation/commercial-review")
    public ActivationView commercialReview(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return activations.markCommercialReview(settlementId, authentication.getName());
    }

    @PostMapping("/settlements/{settlementId}/activation/contracted")
    public ActivationView contracted(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return activations.markContracted(settlementId, authentication.getName());
    }

    @PostMapping("/settlements/{settlementId}/activation/activate-season")
    public ActivationView activateSeason(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return activations.activateSeason(settlementId, authentication.getName());
    }

    @GetMapping("/settlements/{settlementId}/telegram-pairing")
    public TelegramPairingView telegramStatus(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return telegram.status(settlementId);
    }

    @PostMapping("/settlements/{settlementId}/telegram-pairing")
    public TelegramPairingView telegramPairing(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return telegram.generate(settlementId, authentication.getName());
    }

    @PostMapping("/integrations/telegram/webhook")
    public TelegramWebhookResult telegramWebhook(
        @RequestHeader(name = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret,
        @RequestBody JsonNode update) {
        return telegram.handleWebhook(secret, update);
    }
}
