package com.snowops.web;

import com.snowops.common.DomainEnums.ActivationStatus;
import com.snowops.common.DomainEnums.ProductMode;
import com.snowops.web.ApiModels.WorkSessionView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class ActivationApiModels {
    private ActivationApiModels() {
    }

    public record ActivationStartRequest(
        @Size(max = 80) String source
    ) {
    }

    public record ActivationBootstrapRequest(
        @Size(max = 255) String contractorName,
        @Size(max = 255) String driverName,
        @Size(max = 64) String driverPhone,
        @Size(max = 255) String vehicleName,
        @Min(1) @Max(1_000_000_000L) Long hourlyRateRub
    ) {
    }

    public record FirstRunRequest(
        @NotBlank @Size(max = 1000) String reason,
        @Size(max = 255) String driverName,
        @Min(1) @Max(1_000_000_000L) Long hourlyRateRub
    ) {
    }

    public record ActivationView(
        UUID campaignId,
        UUID settlementId,
        ProductMode productMode,
        ActivationStatus status,
        Instant createdAt,
        Instant expiresAt,
        int completedSteps,
        int totalSteps,
        boolean roadsReady,
        boolean planReady,
        boolean resourcesReady,
        boolean seasonReady,
        boolean telegramReady,
        boolean firstRunReady,
        boolean resultReady,
        long roadsCount,
        long priorityRoadsCount,
        UUID planId,
        UUID contractorId,
        UUID vehicleId,
        UUID seasonBudgetId,
        String publicPath,
        long seasonOfferRub,
        LocalDate offerValidUntil,
        String offerTerms,
        WorkSessionView firstSession,
        String nextAction,
        String nextActionPath
    ) {
    }

    public record TelegramPairingView(
        boolean configured,
        boolean paired,
        String deepLink,
        String targetMask,
        Instant expiresAt
    ) {
    }

    public record TelegramWebhookResult(boolean accepted, String message) {
    }
}
