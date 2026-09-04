package com.snowops.service;

import com.snowops.common.DomainEnums.ActivationStatus;
import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.GpsSourceType;
import com.snowops.common.DomainEnums.ProductMode;
import com.snowops.common.DomainEnums.RoadPriority;
import com.snowops.common.DomainEnums.SeasonStatus;
import com.snowops.common.DomainEnums.VehicleType;
import com.snowops.common.DomainEnums.WeatherEventType;
import com.snowops.common.DomainEnums.WeatherSource;
import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.data.ActivationRepository;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.ActivationCampaign;
import com.snowops.model.CleaningPlan;
import com.snowops.model.Contractor;
import com.snowops.model.RoadSegment;
import com.snowops.model.SeasonBudget;
import com.snowops.model.Settlement;
import com.snowops.model.Vehicle;
import com.snowops.model.WorkSession;
import com.snowops.web.ActivationApiModels.ActivationBootstrapRequest;
import com.snowops.web.ActivationApiModels.ActivationStartRequest;
import com.snowops.web.ActivationApiModels.ActivationView;
import com.snowops.web.ActivationApiModels.FirstRunRequest;
import com.snowops.web.ApiModels.CleaningPlanRequest;
import com.snowops.web.ApiModels.ContractorRequest;
import com.snowops.web.ApiModels.VehicleRequest;
import com.snowops.web.ApiModels.WeatherEventRequest;
import com.snowops.web.ApiModels.WorkSessionRequest;
import com.snowops.web.ApiModels.WorkSessionView;
import com.snowops.web.OperationApiModels.SeasonBudgetRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
public class ActivationService {
    private static final int ACTIVATION_DAYS = 30;
    private static final long DEFAULT_HOURLY_RATE_RUB = 1_500L;

    private final SnowOpsRepository repository;
    private final OperationsRepository operations;
    private final ActivationRepository activations;
    private final SettlementService settlements;
    private final OperationsService operationsService;
    private final SeasonLifecycleService seasons;
    private final WorkSessionCreationService sessions;
    private final ApiMapper mapper;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SnowOpsTime time;
    private final boolean mediaFeatureEnabled;
    private final long settlementSeasonOfferRub;

    public ActivationService(SnowOpsRepository repository,
                             OperationsRepository operations,
                             ActivationRepository activations,
                             SettlementService settlements,
                             OperationsService operationsService,
                             SeasonLifecycleService seasons,
                             WorkSessionCreationService sessions,
                             ApiMapper mapper,
                             AuditService audit,
                             NotificationService notifications,
                             SnowOpsTime time,
                             @Value("${snowops.features.media-capture-enabled:false}") boolean mediaFeatureEnabled,
                             @Value("${snowops.commercial.settlement-season-offer-rub:29900}") long settlementSeasonOfferRub) {
        this.repository = repository;
        this.operations = operations;
        this.activations = activations;
        this.settlements = settlements;
        this.operationsService = operationsService;
        this.seasons = seasons;
        this.sessions = sessions;
        this.mapper = mapper;
        this.audit = audit;
        this.notifications = notifications;
        this.time = time;
        this.mediaFeatureEnabled = mediaFeatureEnabled;
        this.settlementSeasonOfferRub = Math.max(1L, settlementSeasonOfferRub);
    }

    @Transactional(readOnly = true)
    public ActivationView get(UUID settlementId) {
        Settlement settlement = repository.require(Settlement.class, settlementId);
        ActivationCampaign campaign = activations.open(settlementId)
            .orElseGet(() -> activations.latest(settlementId).orElse(null));
        return view(settlement, campaign);
    }

    @Transactional
    public ActivationView start(UUID settlementId, ActivationStartRequest request, String username) {
        Settlement settlement = repository.requireSettlementForUpdate(settlementId);
        ActivationCampaign latest = activations.latestForUpdate(settlementId).orElse(null);
        requirePilotRestartAllowed(settlement, latest);
        ActivationCampaign campaign = latest != null && openStatus(latest.getStatus())
            ? latest : newCampaign(settlement, request, username);
        if (campaign.getId() == null) repository.save(campaign);
        if (settlement.getProductMode() != ProductMode.FIRST_SNOWFALL) {
            settlement.setProductMode(ProductMode.FIRST_SNOWFALL);
            audit.settlement(settlement, AuditEventType.PRODUCT_MODE_CHANGED, actor(username), "ADMIN",
                "Включён режим быстрого запуска «Первый снегопад». ");
        }
        audit.settlement(settlement, AuditEventType.ACTIVATION_STARTED, actor(username), "ADMIN",
            "Запущен сценарий первого снегопада. Источник=" + campaign.getSource() + ".");
        repository.flush();
        return view(settlement, campaign);
    }

    @Transactional
    public ActivationView bootstrap(UUID settlementId, ActivationBootstrapRequest request, String username) {
        Settlement settlement = repository.requireSettlementForUpdate(settlementId);
        ActivationCampaign campaign = requireCampaign(settlement, username);
        List<RoadSegment> winterRoads = repository.roads(settlementId).stream()
            .filter(RoadSegment::isWinterActive).toList();
        if (winterRoads.isEmpty()) {
            throw DomainException.conflict("ACTIVATION_ROADS_REQUIRED",
                "Для быстрого запуска добавьте или импортируйте хотя бы одну зимнюю дорогу.");
        }

        List<CleaningPlan> eligiblePlans = eligiblePlans(settlementId);
        if (eligiblePlans.size() > 1) {
            throw DomainException.conflict("ACTIVATION_PLAN_SELECTION_REQUIRED",
                "Найдено несколько активных планов уборки. Оставьте один активный план или выберите нужный в расширенном режиме.");
        }
        CleaningPlan plan = eligiblePlans.stream().findFirst().orElse(null);
        if (plan == null) {
            UUID planId = settlements.createCleaningPlan(settlementId, new CleaningPlanRequest(
                "Первый снегопад",
                "Автоматически созданный минимальный план из всех активных зимних дорог.",
                true,
                winterRoads.stream().map(RoadSegment::getId).toList())).id();
            plan = repository.require(CleaningPlan.class, planId);
        }

        List<Vehicle> activeVehicles = activeVehicles(settlement);
        if (activeVehicles.size() > 1) {
            throw DomainException.conflict("ACTIVATION_VEHICLE_SELECTION_REQUIRED",
                "Найдено несколько активных машин. Оставьте одну машину для быстрого запуска или создайте выезд в расширенном режиме.");
        }
        Vehicle vehicle = activeVehicles.stream().findFirst().orElse(null);
        Contractor contractor = vehicle == null ? null : vehicle.getContractor();
        if (vehicle != null && contractor == null) {
            throw DomainException.conflict("ACTIVATION_CONTRACTOR_REQUIRED",
                "У выбранной машины не назначен подрядчик. Исправьте карточку техники перед первым выездом.");
        }
        if (contractor == null) {
            UUID contractorId = settlements.createContractor(settlementId, new ContractorRequest(
                normalize(request == null ? null : request.contractorName(), "Зимняя уборка"),
                normalize(request == null ? null : request.driverName(), "Ответственный водитель"),
                request == null ? null : request.driverPhone(),
                "Создано мастером первого снегопада.",
                request == null || request.hourlyRateRub() == null ? DEFAULT_HOURLY_RATE_RUB : request.hourlyRateRub(),
                0)).id();
            contractor = repository.require(Contractor.class, contractorId);
        }
        if (vehicle == null) {
            UUID vehicleId = settlements.createVehicle(settlementId, new VehicleRequest(
                contractor.getId(),
                normalize(request == null ? null : request.vehicleName(), "Трактор"),
                VehicleType.TRACTOR,
                null,
                GpsSourceType.PHONE_WEB,
                "GPS через ссылку водителя; создано мастером первого снегопада.")).id();
            vehicle = repository.require(Vehicle.class, vehicleId);
        }

        SeasonBudget season = ensureActiveSeason(settlement, username);
        campaign.setStatus(ActivationStatus.READY);
        repository.flush();
        audit.settlement(settlement, AuditEventType.ACTIVATION_BOOTSTRAPPED, actor(username), "ADMIN",
            "Минимальная конфигурация готова: дорог=" + winterRoads.size()
                + ", план=" + plan.getId() + ", техника=" + vehicle.getId() + ", сезон=" + season.getId() + ".");
        return view(settlement, campaign);
    }

    @Transactional
    public ActivationView createFirstRun(UUID settlementId, FirstRunRequest request, String username) {
        Settlement settlement = repository.requireSettlementForUpdate(settlementId);
        ActivationCampaign campaign = requireCampaign(settlement, username);
        synchronize(campaign);
        if (campaign.getFirstSession() != null
            && campaign.getFirstSession().getStatus() != WorkSessionStatus.CANCELLED) {
            return view(settlement, campaign);
        }

        List<CleaningPlan> eligiblePlans = eligiblePlans(settlementId);
        if (eligiblePlans.size() > 1) {
            throw DomainException.conflict("ACTIVATION_PLAN_SELECTION_REQUIRED",
                "Найдено несколько активных планов уборки. Выберите один план перед созданием первого выезда.");
        }
        CleaningPlan plan = eligiblePlans.stream().findFirst().orElseThrow(() ->
            DomainException.conflict("ACTIVATION_PLAN_REQUIRED",
                "Сначала подготовьте минимальную конфигурацию первого снегопада."));
        List<Vehicle> activeVehicles = activeVehicles(settlement);
        if (activeVehicles.size() > 1) {
            throw DomainException.conflict("ACTIVATION_VEHICLE_SELECTION_REQUIRED",
                "Найдено несколько активных машин. Выберите одну машину в расширенном режиме перед созданием первого выезда.");
        }
        Vehicle vehicle = activeVehicles.stream().findFirst().orElseThrow(() ->
            DomainException.conflict("ACTIVATION_VEHICLE_REQUIRED", "Сначала добавьте технику для первого выезда."));
        Contractor contractor = vehicle.getContractor();
        if (contractor == null) {
            throw DomainException.conflict("ACTIVATION_CONTRACTOR_REQUIRED",
                "У выбранной машины не назначен подрядчик. Исправьте карточку техники перед первым выездом.");
        }
        ensureActiveSeason(settlement, username);

        Instant now = time.now();
        UUID weatherId = settlements.createWeatherEvent(settlementId, new WeatherEventRequest(
            WeatherEventType.SNOWFALL,
            WeatherSource.ADMIN,
            now,
            null,
            "Пробный первый снегопад SnowOps.",
            "Погодное основание создано мастером быстрого запуска.",
            null,
            null,
            null,
            null,
            "Можно заменить или дополнить фактическими погодными данными после выезда."), actor(username)).id();

        long hourlyRate = request.hourlyRateRub() == null ? defaultRate(contractor) : request.hourlyRateRub();
        WorkSessionView first = sessions.create(new WorkSessionRequest(
            settlementId,
            null,
            null,
            weatherId,
            plan.getId(),
            contractor.getId(),
            vehicle.getId(),
            normalize(request.driverName(), contractor.getContactName()),
            request.reason().trim(),
            WorkSessionMode.TEST,
            Math.max(1L, hourlyRate),
            0,
            BillingMode.HOURLY,
            null,
            0,
            10000,
            "Первый реальный проход: водитель открывает ссылку, принимает условия и запускает фиксацию.",
            "Идёт пробная уборка территории.",
            mediaFeatureEnabled,
            60,
            false,
            10,
            60), actor(username));
        campaign.setFirstSession(repository.require(WorkSession.class, first.id()));
        campaign.setStatus(ActivationStatus.FIRST_RUN_ACTIVE);
        repository.flush();
        audit.settlement(settlement, AuditEventType.ACTIVATION_FIRST_RUN_CREATED, actor(username), "ADMIN",
            "Создан первый TEST-выезд " + first.id() + ". Водительская ссылка готова к отправке.");
        notifications.queue(settlement, "FIRST_SNOWFALL_READY",
            "Первый выезд SnowOps готов. Отправьте водителю ссылку и после завершения проверьте результат.");
        return view(settlement, campaign);
    }

    @Transactional
    public ActivationView convert(UUID settlementId, String username) {
        Settlement settlement = repository.requireSettlementForUpdate(settlementId);
        ActivationCampaign campaign = activations.openForUpdate(settlementId)
            .orElseThrow(() -> DomainException.conflict("ACTIVATION_NOT_ACTIVE", "Активный пробный запуск не найден."));
        synchronize(campaign);
        if (campaign.getFirstSession() == null || campaign.getFirstSession().getStatus() != WorkSessionStatus.PUBLISHED) {
            throw DomainException.conflict("ACTIVATION_RESULT_NOT_PUBLISHED",
                "Перед запросом сезонного продолжения опубликуйте проверенный результат первого выезда.");
        }
        if (campaign.getStatus() == ActivationStatus.SEASON_ACTIVE
            || campaign.getStatus() == ActivationStatus.CONTRACTED
            || campaign.getStatus() == ActivationStatus.COMMERCIAL_REVIEW
            || campaign.getStatus() == ActivationStatus.INTEREST_CONFIRMED) {
            return view(settlement, campaign);
        }
        campaign.setStatus(ActivationStatus.INTEREST_CONFIRMED);
        campaign.setInterestConfirmedAt(time.now());
        if (campaign.getCompletedAt() == null) campaign.setCompletedAt(time.now());
        repository.flush();
        audit.settlement(settlement, AuditEventType.ACTIVATION_INTEREST_CONFIRMED, actor(username), "ADMIN",
            "Клиент запросил сезонное продолжение после пилота. Ориентир предложения="
                + settlementSeasonOfferRub + " ₽; договор и счёт ещё не подтверждены.");
        notifications.queue(settlement, "SEASON_INTEREST_CONFIRMED",
            "Интерес к продолжению SnowOps на сезон зафиксирован. Менеджеру нужно согласовать условия, договор и счёт.");
        return view(settlement, campaign);
    }

    @Transactional
    public ActivationView markCommercialReview(UUID settlementId, String username) {
        Settlement settlement = repository.requireSettlementForUpdate(settlementId);
        ActivationCampaign campaign = activations.latestForUpdate(settlementId)
            .orElseThrow(() -> DomainException.notFound("ACTIVATION_NOT_FOUND", "Пробный запуск не найден."));
        if (campaign.getStatus() != ActivationStatus.INTEREST_CONFIRMED
            && campaign.getStatus() != ActivationStatus.COMMERCIAL_REVIEW) {
            throw DomainException.conflict("ACTIVATION_COMMERCIAL_REVIEW_INVALID",
                "Коммерческую проверку можно начать после подтверждения интереса клиента.");
        }
        campaign.setStatus(ActivationStatus.COMMERCIAL_REVIEW);
        repository.flush();
        audit.settlement(settlement, AuditEventType.ACTIVATION_COMMERCIAL_REVIEW_STARTED,
            actor(username), "SYSTEM", "Начато коммерческое согласование сезонного подключения.");
        return view(settlement, campaign);
    }

    @Transactional
    public ActivationView markContracted(UUID settlementId, String username) {
        Settlement settlement = repository.requireSettlementForUpdate(settlementId);
        ActivationCampaign campaign = activations.latestForUpdate(settlementId)
            .orElseThrow(() -> DomainException.notFound("ACTIVATION_NOT_FOUND", "Пробный запуск не найден."));
        if (campaign.getStatus() != ActivationStatus.COMMERCIAL_REVIEW
            && campaign.getStatus() != ActivationStatus.CONTRACTED) {
            throw DomainException.conflict("ACTIVATION_CONTRACT_INVALID",
                "Договор можно подтвердить после коммерческого согласования.");
        }
        campaign.setStatus(ActivationStatus.CONTRACTED);
        if (campaign.getInterestConfirmedAt() == null) campaign.setInterestConfirmedAt(time.now());
        if (campaign.getCompletedAt() == null) campaign.setCompletedAt(time.now());
        if (campaign.getContractedAt() == null) campaign.setContractedAt(time.now());
        repository.flush();
        audit.settlement(settlement, AuditEventType.ACTIVATION_CONTRACTED, actor(username),
            "SYSTEM", "Договор сезонного подключения подтверждён вне SnowOps.");
        return view(settlement, campaign);
    }

    @Transactional
    public ActivationView activateSeason(UUID settlementId, String username) {
        Settlement settlement = repository.requireSettlementForUpdate(settlementId);
        ActivationCampaign campaign = activations.latestForUpdate(settlementId)
            .orElseThrow(() -> DomainException.notFound("ACTIVATION_NOT_FOUND", "Пробный запуск не найден."));
        if (campaign.getStatus() != ActivationStatus.CONTRACTED) {
            throw DomainException.conflict("ACTIVATION_CONTRACT_REQUIRED",
                "Сезон активируется только после подтверждения договора.");
        }
        Instant now = time.now();
        campaign.setStatus(ActivationStatus.SEASON_ACTIVE);
        campaign.setContractedAt(campaign.getContractedAt() == null ? now : campaign.getContractedAt());
        campaign.setConvertedAt(now);
        settlement.setProductMode(ProductMode.SETTLEMENT);
        repository.flush();
        audit.settlement(settlement, AuditEventType.ACTIVATION_SEASON_ACTIVATED, actor(username), "SYSTEM",
            "После внешнего подтверждения договора объект переведён в сезонный режим.");
        audit.settlement(settlement, AuditEventType.PRODUCT_MODE_CHANGED, actor(username), "SYSTEM",
            "Режим продукта изменён на SETTLEMENT после активации сезона.");
        return view(settlement, campaign);
    }

    private ActivationCampaign requireCampaign(Settlement settlement, String username) {
        ActivationCampaign latest = activations.latestForUpdate(settlement.getId()).orElse(null);
        requirePilotRestartAllowed(settlement, latest);
        if (latest != null && openStatus(latest.getStatus())) return latest;
        ActivationCampaign campaign = newCampaign(settlement, null, username);
        repository.save(campaign);
        settlement.setProductMode(ProductMode.FIRST_SNOWFALL);
        return campaign;
    }

    private ActivationCampaign newCampaign(Settlement settlement, ActivationStartRequest request, String username) {
        ActivationCampaign campaign = new ActivationCampaign();
        campaign.setSettlement(settlement);
        campaign.setStatus(ActivationStatus.SETUP);
        campaign.setSource(normalize(request == null ? null : request.source(), "DIRECT"));
        campaign.setCreatedBy(actor(username));
        campaign.setExpiresAt(time.now().plusSeconds(ACTIVATION_DAYS * 86400L));
        return campaign;
    }

    private void requirePilotRestartAllowed(Settlement settlement, ActivationCampaign latest) {
        if (activations.seasonActiveExists(settlement.getId())
            || (latest != null && latest.getStatus() == ActivationStatus.SEASON_ACTIVE)) {
            throw DomainException.conflict("ACTIVATION_SEASON_ALREADY_ACTIVE",
                "Действующий сезон нельзя вернуть в режим «Первый снегопад». "
                    + "Новый сезонный onboarding запускается отдельной операцией после закрытия текущего сезона.");
        }
    }

    private boolean openStatus(ActivationStatus status) {
        return status == ActivationStatus.SETUP || status == ActivationStatus.READY
            || status == ActivationStatus.FIRST_RUN_ACTIVE || status == ActivationStatus.RESULT_READY
            || status == ActivationStatus.COMPLETED || status == ActivationStatus.OFFER_SHOWN
            || status == ActivationStatus.INTEREST_CONFIRMED || status == ActivationStatus.COMMERCIAL_REVIEW
            || status == ActivationStatus.CONTRACTED;
    }

    private SeasonBudget ensureActiveSeason(Settlement settlement, String username) {
        SeasonBudget active = operations.activeSeasonBudget(settlement.getId()).orElse(null);
        if (active != null) return active;
        SeasonWindow window = winterWindow(settlement);
        SeasonBudget draft = operations.seasonBudgets(settlement.getId()).stream()
            .filter(item -> item.getStatus() == SeasonStatus.DRAFT)
            .filter(item -> !item.getSeasonStart().isAfter(window.end()) && !item.getSeasonEnd().isBefore(window.start()))
            .findFirst().orElse(null);
        if (draft == null) {
            UUID id = operationsService.createBudget(new SeasonBudgetRequest(
                settlement.getId(), window.start(), window.end(), 0, 80)).id();
            draft = operations.requireSeasonBudget(id);
        }
        seasons.activate(draft.getId(), draft.getVersion(), actor(username));
        return operations.requireSeasonBudget(draft.getId());
    }

    private SeasonWindow winterWindow(Settlement settlement) {
        LocalDate today = time.now().atZone(ZoneId.of(settlement.getTimezone())).toLocalDate();
        int startYear = today.getMonthValue() >= Month.JUNE.getValue() ? today.getYear() : today.getYear() - 1;
        return new SeasonWindow(LocalDate.of(startYear, 9, 1), LocalDate.of(startYear + 1, 5, 31));
    }

    private void synchronize(ActivationCampaign campaign) {
        if (campaign == null || commercialStatus(campaign.getStatus())
            || campaign.getStatus() == ActivationStatus.EXPIRED) return;
        Instant now = time.now();
        if (campaign.getExpiresAt() != null && !campaign.getExpiresAt().isAfter(now)
            && campaign.getStatus() != ActivationStatus.COMPLETED) {
            campaign.setStatus(ActivationStatus.EXPIRED);
            return;
        }
        WorkSession first = campaign.getFirstSession();
        if (first == null) return;
        switch (first.getStatus()) {
            case PLANNED, ACTIVE, PAUSED -> campaign.setStatus(ActivationStatus.FIRST_RUN_ACTIVE);
            case COMPLETED, REVIEWED -> campaign.setStatus(ActivationStatus.RESULT_READY);
            case PUBLISHED -> {
                campaign.setStatus(ActivationStatus.COMPLETED);
                if (campaign.getCompletedAt() == null) campaign.setCompletedAt(now);
            }
            case CANCELLED -> campaign.setStatus(ActivationStatus.READY);
        }
    }

    private ActivationView view(Settlement settlement, ActivationCampaign campaign) {
        List<RoadSegment> roads = repository.roads(settlement.getId()).stream().filter(RoadSegment::isWinterActive).toList();
        List<CleaningPlan> eligiblePlans = eligiblePlans(settlement.getId());
        boolean planAmbiguous = eligiblePlans.size() > 1;
        CleaningPlan plan = eligiblePlans.size() == 1 ? eligiblePlans.get(0) : null;
        List<Vehicle> activeVehicles = activeVehicles(settlement);
        boolean vehicleAmbiguous = activeVehicles.size() > 1;
        Vehicle vehicle = activeVehicles.size() == 1 ? activeVehicles.get(0) : null;
        Contractor contractor = vehicle == null ? null : vehicle.getContractor();
        SeasonBudget season = operations.activeSeasonBudget(settlement.getId()).orElse(null);
        WorkSession first = campaign == null ? null : campaign.getFirstSession();
        WorkSessionView firstView = first == null ? null : mapper.workSession(first, true, true);
        boolean roadsReady = !roads.isEmpty();
        boolean planReady = plan != null;
        boolean resourcesReady = contractor != null && vehicle != null;
        boolean seasonReady = season != null;
        boolean telegramReady = activations.enabledTelegramTargetExists(settlement.getId());
        boolean firstRunReady = first != null && first.getStatus() != WorkSessionStatus.CANCELLED;
        boolean resultReady = first != null && (first.getStatus() == WorkSessionStatus.COMPLETED
            || first.getStatus() == WorkSessionStatus.REVIEWED || first.getStatus() == WorkSessionStatus.PUBLISHED);
        boolean minimumConfigurationReady = planReady && resourcesReady && seasonReady;
        int completed = (roadsReady ? 1 : 0) + (minimumConfigurationReady ? 1 : 0)
            + (telegramReady ? 1 : 0) + (firstRunReady ? 1 : 0) + (resultReady ? 1 : 0);
        NextAction next = nextAction(settlement, roadsReady, planReady, resourcesReady, seasonReady,
            planAmbiguous, vehicleAmbiguous, telegramReady, first, resultReady);
        long priorityRoads = roads.stream().filter(item -> item.getPriority() == RoadPriority.CRITICAL
            || item.getPriority() == RoadPriority.MAIN).count();
        return new ActivationView(
            campaign == null ? null : campaign.getId(), settlement.getId(), settlement.getProductMode(),
            effectiveStatus(campaign),
            campaign == null ? null : campaign.getCreatedAt(), campaign == null ? null : campaign.getExpiresAt(),
            completed, 5, roadsReady, planReady, resourcesReady, seasonReady, telegramReady, firstRunReady, resultReady,
            roads.size(), priorityRoads, plan == null ? null : plan.getId(), contractor == null ? null : contractor.getId(),
            vehicle == null ? null : vehicle.getId(), season == null ? null : season.getId(),
            "/p/" + settlement.getPublicSlug(), settlementSeasonOfferRub,
            campaign == null || campaign.getExpiresAt() == null ? null
                : campaign.getExpiresAt().atZone(ZoneId.of(settlement.getTimezone())).toLocalDate(),
            "Ориентировочная цена сезона для небольшой территории. Счёт и договор подтверждаются отдельно; нажатие фиксирует только интерес к продолжению и не активирует сезон.",
            firstView, next.label(), next.path());
    }

    private NextAction nextAction(Settlement settlement, boolean roadsReady, boolean planReady,
                                  boolean resourcesReady, boolean seasonReady, boolean planAmbiguous,
                                  boolean vehicleAmbiguous, boolean telegramReady, WorkSession first,
                                  boolean resultReady) {
        String root = "/admin/settlements/" + settlement.getId();
        if (!roadsReady) return new NextAction("Добавить дороги территории", root + "/map");
        if (planAmbiguous) return new NextAction("Оставить один активный план уборки", root + "/work-sessions");
        if (vehicleAmbiguous) return new NextAction("Выбрать одну машину для быстрого запуска", root + "/resources");
        if (!planReady || !resourcesReady || !seasonReady) return new NextAction("Подготовить минимальную конфигурацию", root + "/first-snowfall");
        if (!telegramReady) return new NextAction("Подключить Telegram", root + "/first-snowfall");
        if (first == null || first.getStatus() == WorkSessionStatus.CANCELLED) return new NextAction("Создать первый выезд", root + "/first-snowfall");
        if (first.getStatus() == WorkSessionStatus.PLANNED || first.getStatus() == WorkSessionStatus.ACTIVE
            || first.getStatus() == WorkSessionStatus.PAUSED) return new NextAction("Передать ссылку водителю", root + "/first-snowfall");
        if (!resultReady) return new NextAction("Дождаться результата", "/admin/work-sessions/" + first.getId());
        if (first.getStatus() == WorkSessionStatus.COMPLETED) return new NextAction("Проверить результат", "/admin/work-sessions/" + first.getId());
        if (first.getStatus() == WorkSessionStatus.REVIEWED) return new NextAction("Опубликовать жителям", "/admin/work-sessions/" + first.getId());
        return new NextAction("Открыть публичный результат", "/p/" + settlement.getPublicSlug());
    }


    private List<CleaningPlan> eligiblePlans(UUID settlementId) {
        return repository.cleaningPlans(settlementId).stream()
            .filter(CleaningPlan::isActive)
            .filter(candidate -> !repository.cleaningPlanSegments(candidate.getId()).isEmpty())
            .toList();
    }

    private List<Vehicle> activeVehicles(Settlement settlement) {
        return repository.vehicles(settlement).stream().filter(Vehicle::isActive).toList();
    }

    private ActivationStatus effectiveStatus(ActivationCampaign campaign) {
        if (campaign == null) return ActivationStatus.SETUP;
        if (commercialStatus(campaign.getStatus()) || campaign.getStatus() == ActivationStatus.EXPIRED) {
            return campaign.getStatus();
        }
        Instant now = time.now();
        if (campaign.getExpiresAt() != null && !campaign.getExpiresAt().isAfter(now)
            && campaign.getStatus() != ActivationStatus.COMPLETED) {
            return ActivationStatus.EXPIRED;
        }
        WorkSession first = campaign.getFirstSession();
        if (first == null) return campaign.getStatus();
        return switch (first.getStatus()) {
            case PLANNED, ACTIVE, PAUSED -> ActivationStatus.FIRST_RUN_ACTIVE;
            case COMPLETED, REVIEWED -> ActivationStatus.RESULT_READY;
            case PUBLISHED -> ActivationStatus.COMPLETED;
            case CANCELLED -> ActivationStatus.READY;
        };
    }

    private boolean commercialStatus(ActivationStatus status) {
        return status == ActivationStatus.OFFER_SHOWN
            || status == ActivationStatus.INTEREST_CONFIRMED
            || status == ActivationStatus.COMMERCIAL_REVIEW
            || status == ActivationStatus.CONTRACTED
            || status == ActivationStatus.SEASON_ACTIVE
            || status == ActivationStatus.DECLINED;
    }

    private long defaultRate(Contractor contractor) {
        return Math.max(1L, contractor.getDefaultHourlyRateKopecks() / 100L);
    }

    private String normalize(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private String actor(String value) {
        return value == null || value.isBlank() ? "system" : value;
    }

    private record SeasonWindow(LocalDate start, LocalDate end) {
    }

    private record NextAction(String label, String path) {
    }
}
