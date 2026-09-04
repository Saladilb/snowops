package com.snowops.service;

import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.ProductMode;
import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.OperationsRepository;
import com.snowops.model.Contractor;
import com.snowops.model.ContractorRate;
import com.snowops.model.ResidentIssue;
import com.snowops.model.Vehicle;
import com.snowops.model.WorkSession;
import com.snowops.web.ResidentIssueApiModels.ResidentRepeatRunPreview;
import com.snowops.web.ResidentIssueApiModels.ResidentRepeatRunRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalTime;
import java.util.HexFormat;
import java.util.UUID;

/** Resolves the exact repeat-run tariff before a session is created. */
@Service
public class ResidentRepeatRunBillingService {
    private final OperationsRepository operations;
    private final SnowOpsTime time;

    public ResidentRepeatRunBillingService(OperationsRepository operations, SnowOpsTime time) {
        this.operations = operations;
        this.time = time;
    }

    @Transactional(readOnly = true)
    public ResolvedBilling resolve(ResidentIssue issue,
                                   Vehicle vehicle,
                                   Contractor contractor,
                                   WorkSession parent,
                                   ResidentRepeatRunRequest request) {
        ResidentRepeatRunRequest options = request == null
            ? emptyRequest() : request;
        WorkSessionMode mode = resolveMode(issue, parent, options.sessionMode());
        boolean pilotParent = parent != null && parent.getSessionMode() == WorkSessionMode.TEST
            && issue.getSettlement().getProductMode() != ProductMode.FIRST_SNOWFALL;

        boolean explicitNonBillableTest = mode == WorkSessionMode.TEST
            && (options.billingMode() == null || options.billingMode() == BillingMode.HOURLY)
            && options.hourlyRateRub() != null && options.hourlyRateRub() == 0
            && (options.fixedFeeRub() == null || options.fixedFeeRub() == 0);
        ContractorRate activeRate = explicitNonBillableTest || contractor == null ? null
            : operations.activeRate(contractor.getId(), issue.getSettlement().getId(), time.now()).orElse(null);
        boolean manualTariff = options.billingMode() != null || options.hourlyRateRub() != null
            || options.fixedFeeRub() != null || options.minBillableMinutes() != null
            || options.roundingMinutes() != null;
        boolean compatibleParent = parent != null && parent.getVehicle() != null
            && parent.getVehicle().getId().equals(vehicle.getId())
            && sameContractor(parent.getContractor(), contractor);

        String source;
        String sourceLabel;
        BillingMode billingMode;
        long hourlyRateRub;
        long fixedFeeRub;
        int minBillableMinutes;
        int roundingMinutes;
        int nightRateMultiplierBps;
        String nightWindow;
        ContractorRate snapshot;

        if (explicitNonBillableTest) {
            source = "NON_BILLABLE_TEST";
            sourceLabel = "Неоплачиваемый пробный выезд";
            billingMode = BillingMode.HOURLY;
            hourlyRateRub = 0;
            fixedFeeRub = 0;
            minBillableMinutes = 0;
            roundingMinutes = 0;
            nightRateMultiplierBps = 10000;
            nightWindow = null;
            snapshot = null;
        } else if (activeRate != null) {
            source = "ACTIVE_CONTRACTOR_RATE";
            sourceLabel = "Действующий тариф подрядчика";
            billingMode = activeRate.getBillingMode();
            hourlyRateRub = rubles(activeRate.getHourlyRateKopecks());
            fixedFeeRub = rubles(activeRate.getFixedFeeKopecks());
            minBillableMinutes = activeRate.getMinBillableMinutes();
            roundingMinutes = activeRate.getRoundingMinutes();
            nightRateMultiplierBps = activeRate.getNightRateMultiplierBps();
            nightWindow = window(activeRate.getNightStartsAt(), activeRate.getNightEndsAt());
            snapshot = activeRate;
        } else if (!manualTariff && compatibleParent) {
            source = "PARENT_SESSION";
            sourceLabel = "Условия последнего релевантного выезда";
            billingMode = parent.getBillingMode();
            hourlyRateRub = rubles(parent.getHourlyRateKopecks());
            fixedFeeRub = rubles(parent.getFixedFeeKopecks());
            minBillableMinutes = parent.getMinBillableMinutes();
            roundingMinutes = parent.getRoundingMinutes();
            snapshot = parent.getTariffSnapshot();
            nightRateMultiplierBps = snapshot == null ? 10000 : parent.getNightRateMultiplierBps();
            nightWindow = snapshot == null ? null
                : window(snapshot.getNightStartsAt(), snapshot.getNightEndsAt());
        } else if (!manualTariff && contractor != null && contractor.getDefaultHourlyRateKopecks() > 0) {
            source = "CONTRACTOR_DEFAULT";
            sourceLabel = "Базовая ставка подрядчика";
            billingMode = BillingMode.HOURLY;
            hourlyRateRub = rubles(contractor.getDefaultHourlyRateKopecks());
            fixedFeeRub = 0;
            minBillableMinutes = contractor.getMinBillableMinutes();
            roundingMinutes = 0;
            nightRateMultiplierBps = 10000;
            nightWindow = null;
            snapshot = null;
        } else {
            source = "MANUAL";
            sourceLabel = "Условия, указанные управляющим";
            billingMode = options.billingMode() == null ? BillingMode.HOURLY : options.billingMode();
            hourlyRateRub = options.hourlyRateRub() == null ? 0 : options.hourlyRateRub();
            fixedFeeRub = options.fixedFeeRub() == null ? 0 : options.fixedFeeRub();
            minBillableMinutes = options.minBillableMinutes() == null ? 0 : options.minBillableMinutes();
            roundingMinutes = options.roundingMinutes() == null ? 0 : options.roundingMinutes();
            nightRateMultiplierBps = 10000;
            nightWindow = null;
            snapshot = null;
        }

        validate(mode, billingMode, hourlyRateRub, fixedFeeRub, minBillableMinutes, roundingMinutes);
        boolean billable = hourlyRateRub > 0 || fixedFeeRub > 0;
        String fingerprint = fingerprint(issue, vehicle, contractor, parent, mode, source, snapshot,
            billingMode, hourlyRateRub, fixedFeeRub, minBillableMinutes, roundingMinutes,
            nightRateMultiplierBps, nightWindow);
        String warning = pilotParent
            ? "Исходный контекст взят из пилотного TEST-выезда. Для активного сезона выбран официальный REAL-режим; проверьте тариф перед подтверждением."
            : source.equals("ACTIVE_CONTRACTOR_RATE")
                ? "При создании будет применён действующий тариф подрядчика, даже если вручную были введены другие суммы."
                : source.equals("PARENT_SESSION")
                    ? "Условия унаследованы из последнего релевантного выезда и требуют явного подтверждения."
                    : null;
        ResidentRepeatRunPreview preview = new ResidentRepeatRunPreview(
            mode, source, sourceLabel, billable, billingMode, hourlyRateRub, fixedFeeRub,
            minBillableMinutes, roundingMinutes, nightRateMultiplierBps, nightWindow,
            fingerprint, pilotParent, warning);
        return new ResolvedBilling(preview, snapshot);
    }

    private WorkSessionMode resolveMode(ResidentIssue issue, WorkSession parent, WorkSessionMode requested) {
        if (requested != null) return requested;
        if (issue.getSettlement().getProductMode() != ProductMode.FIRST_SNOWFALL) {
            return WorkSessionMode.REAL;
        }
        return parent == null ? WorkSessionMode.TEST : parent.getSessionMode();
    }

    private void validate(WorkSessionMode mode, BillingMode billingMode, long hourlyRateRub,
                          long fixedFeeRub, int minBillableMinutes, int roundingMinutes) {
        if (hourlyRateRub < 0 || fixedFeeRub < 0) {
            throw DomainException.badRequest("RESIDENT_REPEAT_TARIFF_NEGATIVE",
                "Ставка и фиксированная часть не могут быть отрицательными.");
        }
        if (minBillableMinutes < 0 || minBillableMinutes > 10080) {
            throw DomainException.badRequest("RESIDENT_REPEAT_MIN_BILLABLE_INVALID",
                "Минимальное оплачиваемое время должно быть от 0 до 10080 минут.");
        }
        if (roundingMinutes < 0 || roundingMinutes > 1440) {
            throw DomainException.badRequest("RESIDENT_REPEAT_ROUNDING_INVALID",
                "Шаг округления должен быть от 0 до 1440 минут.");
        }
        if (billingMode == BillingMode.FIXED && fixedFeeRub <= 0) {
            throw DomainException.badRequest("RESIDENT_REPEAT_FIXED_FEE_REQUIRED",
                "Для фиксированного тарифа укажите фиксированную сумму больше нуля.");
        }
        if (billingMode == BillingMode.HOURLY && hourlyRateRub <= 0 && mode != WorkSessionMode.TEST) {
            throw DomainException.badRequest("RESIDENT_REPEAT_HOURLY_RATE_REQUIRED",
                "Для официального почасового выезда требуется ставка больше нуля.");
        }
        if (billingMode == BillingMode.HOURLY_WITH_FIXED_FEE
            && (hourlyRateRub <= 0 || fixedFeeRub <= 0)) {
            throw DomainException.badRequest("RESIDENT_REPEAT_MIXED_TARIFF_REQUIRED",
                "Для смешанного тарифа нужны и почасовая ставка, и фиксированная часть.");
        }
    }

    private String fingerprint(ResidentIssue issue, Vehicle vehicle, Contractor contractor,
                               WorkSession parent, WorkSessionMode mode, String source,
                               ContractorRate snapshot, BillingMode billingMode,
                               long hourlyRateRub, long fixedFeeRub, int minBillableMinutes,
                               int roundingMinutes, int nightRateMultiplierBps, String nightWindow) {
        String value = String.join("|",
            issue.getId().toString(), Long.toString(issue.getVersion()), vehicle.getId().toString(),
            Long.toString(vehicle.getVersion()), id(contractor), contractor == null ? "-" : Long.toString(contractor.getVersion()),
            id(parent), parent == null ? "-" : Long.toString(parent.getVersion()), mode.name(), source, id(snapshot),
            snapshot == null ? "-" : Long.toString(snapshot.getVersion()), billingMode.name(),
            Long.toString(hourlyRateRub), Long.toString(fixedFeeRub),
            Integer.toString(minBillableMinutes), Integer.toString(roundingMinutes),
            Integer.toString(nightRateMultiplierBps), nightWindow == null ? "-" : nightWindow);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private boolean sameContractor(Contractor left, Contractor right) {
        return left == null ? right == null : right != null && left.getId().equals(right.getId());
    }

    private String id(Object value) {
        if (value == null) return "-";
        if (value instanceof Contractor c) return c.getId().toString();
        if (value instanceof WorkSession s) return s.getId().toString();
        if (value instanceof ContractorRate r) return r.getId().toString();
        return UUID.nameUUIDFromBytes(value.toString().getBytes(StandardCharsets.UTF_8)).toString();
    }

    private long rubles(long kopecks) {
        return MoneySupport.kopecksToRubles(kopecks).longValue();
    }

    private String window(LocalTime start, LocalTime end) {
        return start == null || end == null ? null : start + "–" + end;
    }

    private ResidentRepeatRunRequest emptyRequest() {
        return new ResidentRepeatRunRequest(null, null, null, null, null, null, null,
            null, null, null, null, false, null);
    }

    public record ResolvedBilling(ResidentRepeatRunPreview preview, ContractorRate tariffSnapshot) {
    }
}
