package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.WorkOperationStatus;
import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.CleaningPlan;
import com.snowops.model.Contractor;
import com.snowops.model.ContractorRate;
import com.snowops.model.Settlement;
import com.snowops.model.Vehicle;
import com.snowops.model.WeatherEvent;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.WorkSessionRequest;
import com.snowops.web.ApiModels.WorkSessionView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Service
public class WorkSessionCreationService {
    private final SnowOpsRepository repository;
    private final OperationsRepository operations;
    private final ApiMapper mapper;
    private final DriverLinkService driverLinks;
    private final OperationLifecycleService lifecycle;
    private final AuditService audit;
    private final boolean mediaFeatureEnabled;
    private final SensitiveDataCipher sensitiveDataCipher;
    private final SnowOpsTime time;
    private final SecureRandom secureRandom = new SecureRandom();

    public WorkSessionCreationService(SnowOpsRepository repository,
                                      OperationsRepository operations,
                                      ApiMapper mapper,
                                      DriverLinkService driverLinks,
                                      OperationLifecycleService lifecycle,
                                      AuditService audit, SensitiveDataCipher sensitiveDataCipher, SnowOpsTime time,
                                      @Value("${snowops.features.media-capture-enabled:false}") boolean mediaFeatureEnabled) {
        this.repository = repository;
        this.operations = operations;
        this.mapper = mapper;
        this.driverLinks = driverLinks;
        this.lifecycle = lifecycle;
        this.audit = audit;
        this.sensitiveDataCipher = sensitiveDataCipher;
        this.time = time;
        this.mediaFeatureEnabled = mediaFeatureEnabled;
    }

    /** Test/backward-compatible assembly for legacy unit fixtures. */
    WorkSessionCreationService(SnowOpsRepository repository,
                               OperationsRepository operations,
                               ApiMapper mapper,
                               DriverLinkService driverLinks,
                               OperationLifecycleService lifecycle,
                               AuditService audit,
                               boolean mediaFeatureEnabled) {
        this(repository, operations, mapper, driverLinks, lifecycle, audit,
            new SensitiveDataCipher("snowops-test-sensitive-data-secret-32-characters-minimum"),
            new SnowOpsTime(), mediaFeatureEnabled);
    }

    @Transactional
    public WorkSessionView create(WorkSessionRequest request, String username) {
        return createInternal(request, username, false);
    }

    @Transactional
    public WorkSessionView createWithExplicitTariff(WorkSessionRequest request, String username) {
        return createInternal(request, username, true);
    }

    private WorkSessionView createInternal(WorkSessionRequest request, String username,
                                           boolean forceExplicitTariff) {
        Settlement settlement = repository.require(Settlement.class, request.settlementId());
        WeatherEvent weather = optional(request.weatherEventId(), WeatherEvent.class);
        CleaningPlan plan = optional(request.cleaningPlanId(), CleaningPlan.class);
        Contractor contractor = optional(request.contractorId(), Contractor.class);
        Vehicle vehicle = optional(request.vehicleId(), Vehicle.class);
        WorkSession correctiveParent = request.correctiveParentSessionId() == null ? null
            : repository.requireWorkSessionForUpdate(request.correctiveParentSessionId());
        WorkOperation operation = request.operationId() == null ? null
            : operations.requireOperationForUpdate(request.operationId());
        validateCorrectiveParent(operation, settlement, correctiveParent);
        if (operation != null && closedForNewSessions(operation, correctiveParent != null)) {
            throw DomainException.conflict("WORK_OPERATION_CLOSED",
                correctiveParent == null
                    ? "К завершённой, проверенной, опубликованной или отменённой операции нельзя добавлять обычный выезд."
                    : "Корректирующий выезд можно добавить только до публикации операции.");
        }
        requireSettlement(settlement, weather == null ? null : weather.getSettlement());
        requireSettlement(settlement, operation == null ? null : operation.getSettlement());
        requireSettlement(settlement, plan == null ? null : plan.getSettlement());
        requireSettlement(settlement, vehicle == null ? null : vehicle.getSettlement());
        validateAssignableResources(settlement, plan, contractor, vehicle);
        contractor = resolveContractor(settlement, contractor, vehicle);

        Instant now = time.now();
        operation = resolveOperation(operation, settlement, weather, request, username);
        if (weather == null) weather = operation.getWeatherEvent();

        WorkSession session = new WorkSession();
        session.setSettlement(settlement);
        session.setOperation(operation);
        session.setCorrectiveParentSession(correctiveParent);
        session.setWeatherEvent(weather);
        session.setCleaningPlan(plan);
        session.setContractor(contractor);
        session.setVehicle(vehicle);
        session.setCleaningPlanNameSnapshot(plan == null ? null : plan.getName());
        session.setCleaningPlanDescriptionSnapshot(plan == null ? null : plan.getDescription());
        session.setContractorNameSnapshot(contractor == null ? null : contractor.getName());
        session.setVehicleNameSnapshot(vehicle == null ? null : vehicle.getName());
        session.setVehiclePlateSnapshot(vehicle == null ? null : vehicle.getPlateNumber());
        session.setDriverName(request.driverName());
        session.setStatus(WorkSessionStatus.PLANNED);
        session.setSessionMode(request.sessionMode() == null ? WorkSessionMode.REAL : request.sessionMode());
        session.setReason(request.reason());
        applyTariff(session, contractor, settlement, request, now, forceExplicitTariff);
        applyMediaConfiguration(session, request);
        session.setPlannedComment(request.plannedComment());
        session.setPublicComment(request.publicComment());
        session.setCreatedByUsername(actor(username));
        session.setRecoverySigningSecretCiphertext(sensitiveDataCipher.encryptString(newRecoverySigningSecret()));

        driverLinks.issueInitial(session, now);
        repository.save(session);
        repository.flush();
        freezeRoadScope(session, plan);
        audit.workSession(session, correctiveParent == null ? AuditEventType.SESSION_CREATED : AuditEventType.CORRECTIVE_SESSION_CREATED,
            actor(username), "ADMIN",
            (correctiveParent == null ? "Создан выезд" : "Создан корректирующий выезд для " + correctiveParent.getId())
                + " в операции " + operation.getId() + ": ставка="
                + MoneySupport.kopecksToRubles(session.getHourlyRateKopecks()) + " ₽/ч, режим=" + session.getBillingMode());
        lifecycle.synchronize(session);
        return mapper.workSession(session, true, true);
    }

    private WorkOperation resolveOperation(WorkOperation operation,
                                           Settlement settlement,
                                           WeatherEvent weather,
                                           WorkSessionRequest request,
                                           String username) {
        if (operation == null) {
            var activeSeason = operations.activeSeasonBudgetForUpdate(settlement.getId()).orElseThrow(() ->
                DomainException.conflict("ACTIVE_SEASON_REQUIRED",
                    "Перед созданием выезда активируйте сезон посёлка."));
            SeasonRules.requireActiveForNewOperation(activeSeason);
            WorkOperation created = new WorkOperation();
            created.setSettlement(settlement);
            created.setWeatherEvent(weather);
            created.setSeasonBudget(activeSeason);
            created.setReason(request.reason());
            created.setCreatedByUsername(actor(username));
            operations.save(created);
            return created;
        }
        var lockedSeason = operations.requireSeasonBudgetForUpdate(operation.getSeasonBudget().getId());
        SeasonRules.requireActiveForNewOperation(lockedSeason);
        SeasonRules.requireMutable(operation);
        if (operation.getWeatherEvent() == null && weather != null) {
            operation.setWeatherEvent(weather);
            operations.flush();
        } else if (weather != null && operation.getWeatherEvent() != null
            && !weather.getId().equals(operation.getWeatherEvent().getId())) {
            throw DomainException.badRequest("OPERATION_WEATHER_MISMATCH",
                "Погодное событие выезда не совпадает с погодным событием операции.");
        }
        return operation;
    }

    private Contractor resolveContractor(Settlement settlement, Contractor contractor, Vehicle vehicle) {
        if (vehicle != null && vehicle.getContractor() != null) {
            if (contractor != null && !vehicle.getContractor().getId().equals(contractor.getId())) {
                throw DomainException.badRequest("VEHICLE_CONTRACTOR_MISMATCH",
                    "Выбранная техника закреплена за другим подрядчиком.");
            }
            contractor = vehicle.getContractor();
        }
        if (contractor != null && !contractor.getOrganization().getId().equals(settlement.getOrganization().getId())) {
            throw DomainException.badRequest("CONTRACTOR_SETTLEMENT_MISMATCH",
                "Подрядчик не относится к организации выбранного посёлка.");
        }
        return contractor;
    }

    private void validateAssignableResources(Settlement settlement,
                                             CleaningPlan plan,
                                             Contractor contractor,
                                             Vehicle vehicle) {
        if (plan != null && !plan.isActive()) {
            throw DomainException.conflict("CLEANING_PLAN_ARCHIVED", "Архивный план уборки нельзя использовать для нового выезда.");
        }
        if (vehicle != null && !vehicle.isActive()) {
            throw DomainException.conflict("VEHICLE_INACTIVE", "Неактивную технику нельзя назначить на новый выезд.");
        }
        if (contractor != null && !contractor.getOrganization().getId().equals(settlement.getOrganization().getId())) {
            throw DomainException.badRequest("CONTRACTOR_SETTLEMENT_MISMATCH",
                "Подрядчик не относится к организации выбранного посёлка.");
        }
    }

    private void applyTariff(WorkSession session,
                             Contractor contractor,
                             Settlement settlement,
                             WorkSessionRequest request,
                             Instant now,
                             boolean forceExplicitTariff) {
        boolean explicitNonBillableTest = request.sessionMode() == WorkSessionMode.TEST
            && (request.billingMode() == null || request.billingMode() == BillingMode.HOURLY)
            && request.hourlyRateRub() == 0
            && (request.fixedFeeRub() == null || request.fixedFeeRub() == 0);
        ContractorRate activeRate = explicitNonBillableTest || contractor == null
            || forceExplicitTariff ? null
            : operations.activeRate(contractor.getId(), settlement.getId(), now).orElse(null);
        if (activeRate != null) {
            session.setTariffSnapshot(activeRate);
            session.setHourlyRateKopecks(activeRate.getHourlyRateKopecks());
            session.setMinBillableMinutes(activeRate.getMinBillableMinutes());
            session.setBillingMode(activeRate.getBillingMode());
            session.setFixedFeeKopecks(activeRate.getFixedFeeKopecks());
            session.setRoundingMinutes(activeRate.getRoundingMinutes());
            session.setNightRateMultiplierBps(activeRate.getNightRateMultiplierBps());
        } else {
            session.setHourlyRateKopecks(MoneySupport.rublesToKopecks(request.hourlyRateRub()));
            session.setMinBillableMinutes(request.minBillableMinutes());
            session.setBillingMode(request.billingMode() == null ? BillingMode.HOURLY : request.billingMode());
            session.setFixedFeeKopecks(MoneySupport.rublesToKopecks(
                request.fixedFeeRub() == null ? 0 : request.fixedFeeRub()));
            session.setRoundingMinutes(request.roundingMinutes() == null ? 0 : request.roundingMinutes());
            session.setNightRateMultiplierBps(request.nightRateMultiplierBps() == null
                ? 10000 : request.nightRateMultiplierBps());
        }
        validateCostRules(session);
    }

    private void applyMediaConfiguration(WorkSession session, WorkSessionRequest request) {
        boolean requestedMedia = Boolean.TRUE.equals(request.mediaCaptureEnabled());
        boolean requestedVideo = Boolean.TRUE.equals(request.videoCaptureEnabled());
        if ((requestedMedia || requestedVideo) && !mediaFeatureEnabled) {
            throw DomainException.conflict("MEDIA_CAPTURE_DISABLED",
                "Фото и видео отключены для этого развёртывания. Используйте GPS-режим или включите медиа отдельной настройкой.");
        }
        if (requestedVideo && !requestedMedia) {
            throw DomainException.badRequest("VIDEO_REQUIRES_MEDIA",
                "Для записи видео необходимо включить медиафиксацию.");
        }
        session.setMediaCaptureEnabled(requestedMedia);
        session.setPhotoIntervalSeconds(request.photoIntervalSeconds() == null ? 60 : request.photoIntervalSeconds());
        session.setVideoCaptureEnabled(requestedVideo);
        session.setVideoClipSeconds(request.videoClipSeconds() == null ? 10 : request.videoClipSeconds());
        session.setVideoIntervalSeconds(request.videoIntervalSeconds() == null ? 60 : request.videoIntervalSeconds());
    }

    private void freezeRoadScope(WorkSession session, CleaningPlan plan) {
        var roads = repository.roadsForSession(session);
        if (roads.isEmpty()) {
            throw DomainException.conflict("ROAD_SCOPE_EMPTY",
                "Нельзя создать выезд без дорог: добавьте зимние дороги или наполните выбранный план уборки.");
        }
        var planSegments = plan == null ? List.<com.snowops.model.CleaningPlanSegment>of()
            : repository.cleaningPlanSegments(plan.getId());
        operations.freezeRoadScope(session, roads, planSegments);
        operations.flush();
        audit.workSession(session, AuditEventType.ROAD_SCOPE_FROZEN, actor(session.getCreatedByUsername()), "ADMIN",
            "Состав выезда зафиксирован: дорог=" + roads.size()
                + ". Последующие изменения справочника дорог не меняют этот выезд.");
    }

    private void validateCostRules(WorkSession session) {
        if (session.getMinBillableMinutes() < 0 || session.getMinBillableMinutes() > 10080) {
            throw DomainException.badRequest("MIN_BILLABLE_MINUTES_INVALID",
                "Минимальное оплачиваемое время должно быть в диапазоне от 0 до 10080 минут.");
        }
        if (session.getRoundingMinutes() < 0 || session.getRoundingMinutes() > 1440) {
            throw DomainException.badRequest("ROUNDING_MINUTES_INVALID",
                "Шаг округления должен быть в диапазоне от 0 до 1440 минут.");
        }
        if (session.getBillingMode() == BillingMode.FIXED && session.getFixedFeeKopecks() <= 0) {
            throw DomainException.badRequest("FIXED_FEE_REQUIRED", "Для фиксированного тарифа укажите сумму больше нуля.");
        }
        if (session.getBillingMode() == BillingMode.HOURLY && session.getHourlyRateKopecks() <= 0
            && session.getSessionMode() != WorkSessionMode.TEST) {
            throw DomainException.badRequest("HOURLY_RATE_REQUIRED",
                "Для официального почасового тарифа укажите ставку больше нуля. TEST-выезд может быть неоплачиваемым.");
        }
        if (session.getBillingMode() == BillingMode.HOURLY_WITH_FIXED_FEE && session.getHourlyRateKopecks() <= 0) {
            throw DomainException.badRequest("MIXED_HOURLY_RATE_REQUIRED",
                "Для смешанного тарифа укажите почасовую ставку больше нуля.");
        }
        if (session.getBillingMode() == BillingMode.HOURLY_WITH_FIXED_FEE && session.getFixedFeeKopecks() <= 0) {
            throw DomainException.badRequest("MIXED_FIXED_FEE_REQUIRED",
                "Для смешанного тарифа укажите фиксированную часть больше нуля.");
        }
    }

    private boolean closedForNewSessions(WorkOperation operation, boolean corrective) {
        if (operation.getStatus() == WorkOperationStatus.PUBLISHED
            || operation.getStatus() == WorkOperationStatus.CANCELLED) return true;
        if (corrective) return false;
        if (operation.getStatus() == WorkOperationStatus.COMPLETED
            || operation.getStatus() == WorkOperationStatus.REVIEWED) return true;
        List<WorkSession> existing = operations.sessions(operation.getId());
        return !existing.isEmpty() && existing.stream().allMatch(session ->
            session.getStatus() == WorkSessionStatus.COMPLETED
                || session.getStatus() == WorkSessionStatus.REVIEWED
                || session.getStatus() == WorkSessionStatus.PUBLISHED
                || session.getStatus() == WorkSessionStatus.CANCELLED);
    }

    private void validateCorrectiveParent(WorkOperation operation, Settlement settlement, WorkSession parent) {
        if (parent == null) return;
        if (operation == null || parent.getOperation() == null || !parent.getOperation().getId().equals(operation.getId())) {
            throw DomainException.badRequest("CORRECTIVE_PARENT_OPERATION_MISMATCH",
                "Корректирующий выезд должен относиться к той же операции, что и исходный выезд.");
        }
        if (!parent.getSettlement().getId().equals(settlement.getId())) {
            throw DomainException.badRequest("CORRECTIVE_PARENT_SETTLEMENT_MISMATCH",
                "Исходный и корректирующий выезды должны относиться к одному посёлку.");
        }
        if (parent.getStatus() != WorkSessionStatus.COMPLETED
            && parent.getStatus() != WorkSessionStatus.REVIEWED) {
            throw DomainException.conflict("CORRECTIVE_PARENT_STATUS_INVALID",
                "Корректирующий выезд можно создать только после завершённого или проверенного исходного выезда и до публикации.");
        }
    }

    private <T> T optional(UUID id, Class<T> type) {
        return id == null ? null : repository.require(type, id);
    }

    private void requireSettlement(Settlement expected, Settlement actual) {
        if (actual != null && !actual.getId().equals(expected.getId())) {
            throw DomainException.badRequest("RESOURCE_SETTLEMENT_MISMATCH",
                "Выбранный объект относится к другому посёлку.");
        }
    }

    private String newRecoverySigningSecret() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "admin" : username.trim();
    }
}
