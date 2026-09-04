package com.snowops.service;

import com.snowops.common.VersionGuard;
import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.OrganizationType;
import com.snowops.common.DomainEnums.ProductMode;
import com.snowops.common.DomainEnums.PublicVisibilityProfile;
import com.snowops.common.DomainEnums.ResidentIssueIntakeMode;
import com.snowops.common.DomainEnums.TargetLevel;
import com.snowops.common.DomainEnums.WeatherSource;
import com.snowops.common.GeoSupport;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.UserAccessRepository;
import com.snowops.model.Contractor;
import com.snowops.model.CleaningPlan;
import com.snowops.model.CleaningPlanSegment;
import com.snowops.model.Organization;
import com.snowops.model.RoadSegment;
import com.snowops.model.Settlement;
import com.snowops.model.Vehicle;
import com.snowops.model.WeatherEvent;
import com.snowops.web.ApiModels.CleaningPlanView;
import com.snowops.web.ApiModels.CleaningPlanRequest;
import com.snowops.web.ApiModels.ContractorRequest;
import com.snowops.web.ApiModels.ContractorView;
import com.snowops.web.ApiModels.RoadSegmentRequest;
import com.snowops.web.ApiModels.RoadSegmentView;
import com.snowops.web.ApiModels.SettlementRequest;
import com.snowops.web.ApiModels.SettlementView;
import com.snowops.web.ApiModels.VehicleRequest;
import com.snowops.web.ApiModels.VehicleView;
import com.snowops.web.ApiModels.WeatherEventRequest;
import com.snowops.web.ApiModels.WeatherEventView;
import org.locationtech.jts.geom.LineString;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.regex.Pattern;

@Service
public class SettlementService {
    private static final Pattern SLUG_PATTERN = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");

    private final SnowOpsRepository repository;
    private final UserAccessRepository accessRepository;
    private final ApiMapper mapper;
    private final AuditService auditService;

    public SettlementService(SnowOpsRepository repository, UserAccessRepository accessRepository, ApiMapper mapper, AuditService auditService) {
        this.repository = repository;
        this.accessRepository = accessRepository;
        this.mapper = mapper;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<SettlementView> listSettlements() {
        return repository.settlements().stream().map(mapper::settlement).toList();
    }

    @Transactional(readOnly = true)
    public List<SettlementView> listSettlements(String username) {
        if (accessRepository.hasSystemRole(username)) {
            return listSettlements();
        }
        return accessRepository.settlementsForUser(username).stream().map(mapper::settlement).toList();
    }

    @Transactional(readOnly = true)
    public SettlementView getSettlement(UUID id) {
        return mapper.settlement(repository.require(Settlement.class, id));
    }

    @Transactional
    public SettlementView createSettlement(SettlementRequest request) {
        Organization organization = request.organizationId() == null
            ? repository.firstOrganization().orElseGet(this::createDefaultOrganization)
            : repository.require(Organization.class, request.organizationId());
        Settlement settlement = new Settlement();
        settlement.setOrganization(organization);
        applySettlement(settlement, request);
        repository.save(settlement);
        repository.flush();
        return mapper.settlement(settlement);
    }

    @Transactional
    public SettlementView updateSettlement(UUID id, SettlementRequest request) {
        Settlement settlement = repository.requireSettlementForUpdate(id);
        VersionGuard.require(request.expectedVersion(), settlement.getVersion(), "настройки посёлка");
        if (repository.settlementHasSessions(id)
            && (!settlement.getPublicSlug().equals(request.publicSlug().toLowerCase(Locale.ROOT).trim())
                || !settlement.getTimezone().equals(request.timezone().trim()))) {
            throw DomainException.conflict("SETTLEMENT_IDENTITY_IMMUTABLE",
                "Публичный адрес и часовой пояс нельзя менять после появления истории выездов.");
        }
        applySettlement(settlement, request);
        repository.flush();
        return mapper.settlement(settlement);
    }

    @Transactional
    public void deleteSettlement(UUID id) {
        Settlement settlement = repository.requireSettlementForUpdate(id);
        if (repository.settlementHasSessions(id)) {
            throw DomainException.conflict("SETTLEMENT_HAS_HISTORY",
                "Посёлок содержит историю выездов и не может быть удалён.");
        }
        repository.delete(settlement);
    }

    @Transactional(readOnly = true)
    public List<RoadSegmentView> listRoads(UUID settlementId) {
        repository.require(Settlement.class, settlementId);
        return repository.roads(settlementId).stream().map(mapper::road).toList();
    }

    @Transactional
    public RoadSegmentView createRoad(UUID settlementId, RoadSegmentRequest request) {
        RoadSegment road = new RoadSegment();
        road.setSettlement(repository.require(Settlement.class, settlementId));
        applyRoad(road, request);
        repository.save(road);
        return mapper.road(road);
    }

    @Transactional
    public RoadSegmentView updateRoad(UUID id, RoadSegmentRequest request) {
        RoadSegment road = repository.require(RoadSegment.class, id);
        if (repository.roadHasUnfrozenHistory(id) && roadMateriallyChanged(road, request)) {
            throw DomainException.conflict("ROAD_HAS_OPEN_HISTORY",
                "Участок дороги участвует в незавершённом или старом выезде без зафиксированного снимка отчёта. До публикации можно изменить только примечание.");
        }
        applyRoad(road, request);
        return mapper.road(road);
    }

    @Transactional
    public void deleteRoad(UUID id) {
        RoadSegment road = repository.require(RoadSegment.class, id);
        if (repository.roadHasHistory(id)) {
            throw DomainException.conflict("ROAD_HAS_HISTORY",
                "Участок дороги уже участвует в истории выездов и не может быть удалён.");
        }
        if (repository.roadInCleaningPlan(id)) {
            throw DomainException.conflict("ROAD_IN_CLEANING_PLAN",
                "Участок дороги включён в план уборки и не может быть удалён.");
        }
        repository.delete(road);
    }

    @Transactional(readOnly = true)
    public List<ContractorView> listContractors(UUID settlementId) {
        Settlement settlement = repository.require(Settlement.class, settlementId);
        return repository.contractors(settlement.getOrganization().getId()).stream().map(mapper::contractor).toList();
    }

    @Transactional
    public ContractorView createContractor(UUID settlementId, ContractorRequest request) {
        if (request.minBillableMinutes() < 0 || request.minBillableMinutes() > 10080) {
            throw DomainException.badRequest("MIN_BILLABLE_MINUTES_INVALID",
                "Минимальное оплачиваемое время должно быть в диапазоне от 0 до 10080 минут.");
        }
        Settlement settlement = repository.require(Settlement.class, settlementId);
        Contractor contractor = new Contractor();
        contractor.setOrganization(settlement.getOrganization());
        contractor.setName(request.name());
        contractor.setContactName(request.contactName());
        contractor.setPhone(request.phone());
        contractor.setNotes(request.notes());
        contractor.setDefaultHourlyRateKopecks(MoneySupport.rublesToKopecks(request.defaultHourlyRateRub()));
        contractor.setMinBillableMinutes(request.minBillableMinutes());
        repository.save(contractor);
        return mapper.contractor(contractor);
    }

    @Transactional(readOnly = true)
    public List<VehicleView> listVehicles(UUID settlementId) {
        Settlement settlement = repository.require(Settlement.class, settlementId);
        return repository.vehicles(settlement).stream().map(mapper::vehicle).toList();
    }

    @Transactional
    public VehicleView createVehicle(UUID settlementId, VehicleRequest request) {
        Settlement settlement = repository.require(Settlement.class, settlementId);
        Contractor contractor = request.contractorId() == null ? null : repository.require(Contractor.class, request.contractorId());
        if (contractor != null && !contractor.getOrganization().getId().equals(settlement.getOrganization().getId())) {
            throw DomainException.badRequest("CONTRACTOR_SETTLEMENT_MISMATCH", "Подрядчик не относится к организации выбранного посёлка.");
        }
        Vehicle vehicle = new Vehicle();
        vehicle.setSettlement(settlement);
        vehicle.setContractor(contractor);
        vehicle.setName(request.name());
        vehicle.setType(request.type());
        vehicle.setPlateNumber(request.plateNumber());
        vehicle.setGpsSourceType(request.gpsSourceType());
        vehicle.setNotes(request.notes());
        vehicle.setActive(true);
        repository.save(vehicle);
        return mapper.vehicle(vehicle);
    }

    @Transactional(readOnly = true)
    public List<WeatherEventView> listWeatherEvents(UUID settlementId) {
        repository.require(Settlement.class, settlementId);
        return repository.weatherEvents(settlementId).stream().map(mapper::weather).toList();
    }

    @Transactional
    public WeatherEventView createWeatherEvent(UUID settlementId, WeatherEventRequest request) {
        return createWeatherEvent(settlementId, request, "admin");
    }

    @Transactional
    public WeatherEventView createWeatherEvent(UUID settlementId, WeatherEventRequest request, String username) {
        Settlement settlement = repository.require(Settlement.class, settlementId);
        WeatherEvent event = new WeatherEvent();
        event.setSettlement(settlement);
        applyWeatherEvent(event, request);
        repository.save(event);
        auditService.settlement(settlement, AuditEventType.WEATHER_EVENT_CREATED, actor(username), "ADMIN",
            "Создано погодное основание для будущего выезда: " + event.getType());
        return mapper.weather(event);
    }

    @Transactional
    public WeatherEventView updateWeatherEvent(UUID id, WeatherEventRequest request) {
        WeatherEvent event = repository.require(WeatherEvent.class, id);
        if (repository.weatherEventHasSessions(id)) {
            throw DomainException.conflict("WEATHER_EVENT_HAS_HISTORY",
                "Погодное событие связано с историей выездов и не может быть изменено.");
        }
        applyWeatherEvent(event, request);
        return mapper.weather(event);
    }

    private void applyWeatherEvent(WeatherEvent event, WeatherEventRequest request) {
        if (request.endedAt() != null && request.endedAt().isBefore(request.startedAt())) {
            throw DomainException.badRequest("WEATHER_INTERVAL_INVALID", "Окончание погодного события не может быть раньше начала.");
        }
        event.setType(request.type());
        event.setSource(request.source() == null ? WeatherSource.MANUAL : request.source());
        event.setStartedAt(request.startedAt());
        event.setEndedAt(request.endedAt());
        event.setForecastText(request.forecastText());
        event.setFactText(request.factText());
        event.setSnowDepthCm(request.snowDepthCm());
        event.setPrecipitationMm(request.precipitationMm());
        event.setTemperatureC(request.temperatureC());
        event.setWindMps(request.windMps());
        event.setComment(request.comment());
    }

    @Transactional(readOnly = true)
    public List<CleaningPlanView> listCleaningPlans(UUID settlementId) {
        repository.require(Settlement.class, settlementId);
        return repository.cleaningPlans(settlementId).stream().map(mapper::cleaningPlan).toList();
    }

    @Transactional
    public CleaningPlanView createCleaningPlan(UUID settlementId, CleaningPlanRequest request) {
        CleaningPlan plan = new CleaningPlan();
        plan.setSettlement(repository.require(Settlement.class, settlementId));
        applyCleaningPlan(plan, request);
        repository.save(plan);
        repository.flush();
        replacePlanSegments(plan, request.roadSegmentIds());
        return mapper.cleaningPlan(plan);
    }

    @Transactional
    public CleaningPlanView updateCleaningPlan(UUID id, CleaningPlanRequest request) {
        CleaningPlan plan = repository.require(CleaningPlan.class, id);
        if (repository.cleaningPlanHasSessions(id)) {
            throw DomainException.conflict("CLEANING_PLAN_HAS_HISTORY",
                "План уборки связан с историей выездов и не может быть изменён.");
        }
        applyCleaningPlan(plan, request);
        repository.deleteCleaningPlanSegments(plan.getId());
        replacePlanSegments(plan, request.roadSegmentIds());
        return mapper.cleaningPlan(plan);
    }

    @Transactional
    public void archiveCleaningPlan(UUID id) {
        repository.require(CleaningPlan.class, id).setActive(false);
    }

    private void applySettlement(Settlement settlement, SettlementRequest request) {
        String slug = request.publicSlug().toLowerCase(Locale.ROOT).trim();
        if (!SLUG_PATTERN.matcher(slug).matches()) {
            throw DomainException.badRequest("PUBLIC_SLUG_INVALID", "Публичный адрес может содержать строчные латинские буквы, цифры и дефисы.");
        }
        settlement.setName(request.name().trim());
        settlement.setAddressText(request.addressText());
        settlement.setRegion(request.region());
        settlement.setCityOrDistrict(request.cityOrDistrict());
        try {
            settlement.setTimezone(ZoneId.of(request.timezone().trim()).getId());
        } catch (DateTimeException exception) {
            throw new DomainException(org.springframework.http.HttpStatus.BAD_REQUEST, "TIMEZONE_INVALID", "Укажите корректный часовой пояс IANA, например Europe/Moscow.", exception);
        }
        settlement.setMapCenterLat(request.mapCenterLat());
        settlement.setMapCenterLon(request.mapCenterLon());
        settlement.setMapZoom(request.mapZoom());
        settlement.setPublicSlug(slug);
        settlement.setPublicEnabled(request.publicEnabled());
        settlement.setProductMode(request.productMode() == null ? ProductMode.SETTLEMENT : request.productMode());
        if (request.publicVisibilityProfile() != null) {
            settlement.setPublicVisibilityProfile(request.publicVisibilityProfile());
        } else if (settlement.getPublicVisibilityProfile() == null) {
            settlement.setPublicVisibilityProfile(PublicVisibilityProfile.STATUS_ONLY);
        }
        if (request.publicCompactDefault() != null) {
            settlement.setPublicCompactDefault(request.publicCompactDefault());
        }
        if (request.residentIssueIntakeMode() != null) {
            settlement.setResidentIssueIntakeMode(request.residentIssueIntakeMode());
        } else if (settlement.getResidentIssueIntakeMode() == null) {
            settlement.setResidentIssueIntakeMode(ResidentIssueIntakeMode.PUBLISHED_ONLY);
        }
        if (request.residentIssuePhotoEnabled() != null) {
            settlement.setResidentIssuePhotoEnabled(request.residentIssuePhotoEnabled());
        }
        settlement.setHomesCount(request.homesCount());
        settlement.setGpsRetentionDays(request.gpsRetentionDays() == null ? 180 : request.gpsRetentionDays());
        settlement.setReportRetentionDays(request.reportRetentionDays() == null ? 1095 : request.reportRetentionDays());
        settlement.setEvidenceRetentionHours(request.evidenceRetentionHours() == null ? 72 : request.evidenceRetentionHours());
    }

    private void applyRoad(RoadSegment road, RoadSegmentRequest request) {
        LineString geometry = GeoSupport.lineString(request.coordinates().stream()
            .map(value -> new GeoSupport.LatLon(value.lat(), value.lon()))
            .toList());
        road.setName(request.name().trim());
        road.setGeometry(geometry);
        road.setLengthMeters(GeoSupport.lengthMeters(geometry));
        road.setPriority(request.priority());
        road.setWinterActive(request.winterActive());
        road.setNotes(request.notes());
    }

    private boolean roadMateriallyChanged(RoadSegment road, RoadSegmentRequest request) {
        if (!road.getName().equals(request.name().trim())
            || road.getPriority() != request.priority()
            || road.isWinterActive() != request.winterActive()) {
            return true;
        }
        if (road.getGeometry().getNumPoints() != request.coordinates().size()) {
            return true;
        }
        for (int index = 0; index < request.coordinates().size(); index++) {
            var expected = request.coordinates().get(index);
            var actual = road.getGeometry().getCoordinateN(index);
            if (Math.abs(actual.x - expected.lon()) > 1e-7
                || Math.abs(actual.y - expected.lat()) > 1e-7) {
                return true;
            }
        }
        return false;
    }

    private void applyCleaningPlan(CleaningPlan plan, CleaningPlanRequest request) {
        plan.setName(request.name().trim());
        plan.setDescription(request.description());
        plan.setActive(request.active());
    }

    private void replacePlanSegments(CleaningPlan plan, List<UUID> roadIds) {
        int order = 0;
        for (UUID roadId : roadIds.stream().distinct().toList()) {
            RoadSegment road = repository.require(RoadSegment.class, roadId);
            if (!road.getSettlement().getId().equals(plan.getSettlement().getId())) {
                throw DomainException.badRequest("PLAN_ROAD_SETTLEMENT_MISMATCH", "Участок дороги относится к другому посёлку и не может быть добавлен в план.");
            }
            CleaningPlanSegment segment = new CleaningPlanSegment();
            segment.setPlan(plan);
            segment.setRoadSegment(road);
            segment.setOrderIndex(order++);
            segment.setRequired(true);
            segment.setTargetLevel(TargetLevel.MUST_CLEAN);
            repository.save(segment);
        }
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "admin" : username;
    }

    private Organization createDefaultOrganization() {
        Organization organization = new Organization();
        organization.setName("Новая организация SnowOps");
        organization.setType(OrganizationType.TSN);
        repository.save(organization);
        return organization;
    }
}
