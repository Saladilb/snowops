package com.snowops.web;

import com.snowops.common.DomainException;
import com.fasterxml.jackson.databind.JsonNode;
import com.snowops.service.SettlementService;
import com.snowops.service.RoadImportService;
import com.snowops.service.OsmRoadPreviewService;
import com.snowops.service.WeatherProviderService;
import com.snowops.service.RateLimitService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import java.time.Duration;
import com.snowops.security.AccessControlService;
import org.springframework.security.core.Authentication;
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
import com.snowops.web.ApiModels.OsmPreviewRequest;
import com.snowops.web.ApiModels.OsmRoadPreview;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class SettlementController {
    private final SettlementService service;
    private final RoadImportService roadImportService;
    private final OsmRoadPreviewService osmRoadPreviewService;
    private final WeatherProviderService weatherProviderService;
    private final AccessControlService access;
    private final RateLimitService rateLimitService;
    private final long geoJsonMaxBytes;

    public SettlementController(SettlementService service,
                                RoadImportService roadImportService,
                                OsmRoadPreviewService osmRoadPreviewService,
                                WeatherProviderService weatherProviderService,
                                AccessControlService access,
                                RateLimitService rateLimitService,
                                @Value("${snowops.geojson.max-bytes:5242880}") long geoJsonMaxBytes) {
        this.service = service;
        this.roadImportService = roadImportService;
        this.osmRoadPreviewService = osmRoadPreviewService;
        this.weatherProviderService = weatherProviderService;
        this.access = access;
        this.rateLimitService = rateLimitService;
        this.geoJsonMaxBytes = geoJsonMaxBytes;
    }

    @GetMapping("/settlements")
    public List<SettlementView> settlements(Authentication authentication) {
        return service.listSettlements(access.username(authentication));
    }

    @PostMapping("/settlements")
    @ResponseStatus(HttpStatus.CREATED)
    public SettlementView createSettlement(@Valid @RequestBody SettlementRequest request, Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return service.createSettlement(request);
    }

    @GetMapping("/settlements/{id}")
    public SettlementView settlement(@PathVariable UUID id, Authentication authentication) {
        access.requireCanViewSettlement(authentication, id);
        return service.getSettlement(id);
    }

    @PutMapping("/settlements/{id}")
    public SettlementView updateSettlement(@PathVariable UUID id, @Valid @RequestBody SettlementRequest request,
                                           Authentication authentication) {
        access.requireCanManageSettlement(authentication, id);
        return service.updateSettlement(id, request);
    }

    @DeleteMapping("/settlements/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSettlement(@PathVariable UUID id, Authentication authentication) {
        access.requireSystemAdmin(authentication);
        service.deleteSettlement(id);
    }

    @GetMapping("/settlements/{settlementId}/road-segments")
    public List<RoadSegmentView> roads(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return service.listRoads(settlementId);
    }

    @PostMapping("/settlements/{settlementId}/road-segments")
    @ResponseStatus(HttpStatus.CREATED)
    public RoadSegmentView createRoad(@PathVariable UUID settlementId,
                                      @Valid @RequestBody RoadSegmentRequest request,
                                      Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return service.createRoad(settlementId, request);
    }

    @PostMapping("/settlements/{settlementId}/road-segments/import/geojson")
    @ResponseStatus(HttpStatus.CREATED)
    public List<RoadSegmentView> importGeoJsonRoads(@PathVariable UUID settlementId,
                                                    @RequestBody JsonNode payload,
                                                    Authentication authentication,
                                                    HttpServletRequest request) {
        access.requireCanManageSettlement(authentication, settlementId);
        long declaredLength = request.getContentLengthLong();
        long actualLength = payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        if (declaredLength > geoJsonMaxBytes || actualLength > geoJsonMaxBytes) {
            throw DomainException.payloadTooLarge("GEOJSON_TOO_LARGE",
                "GeoJSON превышает допустимый размер " + geoJsonMaxBytes + " байт.");
        }
        rateLimitService.checkStrict("geojson-import", authentication.getName() + ':' + settlementId, 10, Duration.ofMinutes(1));
        return roadImportService.importRoads(settlementId, payload, authentication.getName());
    }

    @PostMapping("/settlements/{settlementId}/road-segments/import/osm/preview")
    public OsmRoadPreview previewOsmRoads(@PathVariable UUID settlementId,
                                         @Valid @RequestBody OsmPreviewRequest request,
                                         Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        rateLimitService.checkStrict("osm-preview", authentication.getName() + ':' + settlementId, 3, Duration.ofMinutes(1));
        return osmRoadPreviewService.preview(settlementId, request.radiusMeters());
    }

    @PutMapping("/road-segments/{id}")
    public RoadSegmentView updateRoad(@PathVariable UUID id, @Valid @RequestBody RoadSegmentRequest request,
                                      Authentication authentication) {
        access.requireCanManageRoad(authentication, id);
        return service.updateRoad(id, request);
    }

    @DeleteMapping("/road-segments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRoad(@PathVariable UUID id, Authentication authentication) {
        access.requireCanManageRoad(authentication, id);
        service.deleteRoad(id);
    }

    @GetMapping("/settlements/{settlementId}/contractors")
    public List<ContractorView> contractors(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return service.listContractors(settlementId);
    }

    @PostMapping("/settlements/{settlementId}/contractors")
    @ResponseStatus(HttpStatus.CREATED)
    public ContractorView createContractor(@PathVariable UUID settlementId,
                                           @Valid @RequestBody ContractorRequest request,
                                           Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return service.createContractor(settlementId, request);
    }

    @GetMapping("/settlements/{settlementId}/vehicles")
    public List<VehicleView> vehicles(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return service.listVehicles(settlementId);
    }

    @PostMapping("/settlements/{settlementId}/vehicles")
    @ResponseStatus(HttpStatus.CREATED)
    public VehicleView createVehicle(@PathVariable UUID settlementId,
                                     @Valid @RequestBody VehicleRequest request,
                                     Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return service.createVehicle(settlementId, request);
    }

    @GetMapping("/settlements/{settlementId}/weather-events")
    public List<WeatherEventView> weatherEvents(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return service.listWeatherEvents(settlementId);
    }

    @PostMapping("/settlements/{settlementId}/weather-events")
    @ResponseStatus(HttpStatus.CREATED)
    public WeatherEventView createWeatherEvent(@PathVariable UUID settlementId,
                                               @Valid @RequestBody WeatherEventRequest request,
                                               Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return service.createWeatherEvent(settlementId, request, authentication.getName());
    }

    @PostMapping("/settlements/{settlementId}/weather-events/import/provider")
    @ResponseStatus(HttpStatus.CREATED)
    public WeatherEventView importWeatherProvider(@PathVariable UUID settlementId,
                                                  Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        rateLimitService.checkStrict("weather-provider", authentication.getName() + ':' + settlementId, 3, Duration.ofMinutes(5));
        return weatherProviderService.importRecent(settlementId, authentication.getName());
    }

    @PutMapping("/weather-events/{id}")
    public WeatherEventView updateWeatherEvent(@PathVariable UUID id,
                                               @Valid @RequestBody WeatherEventRequest request,
                                               Authentication authentication) {
        access.requireCanManageWeatherEvent(authentication, id);
        return service.updateWeatherEvent(id, request);
    }

    @GetMapping("/settlements/{settlementId}/cleaning-plans")
    public List<CleaningPlanView> cleaningPlans(@PathVariable UUID settlementId, Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return service.listCleaningPlans(settlementId);
    }

    @PostMapping("/settlements/{settlementId}/cleaning-plans")
    @ResponseStatus(HttpStatus.CREATED)
    public CleaningPlanView createCleaningPlan(@PathVariable UUID settlementId,
                                               @Valid @RequestBody CleaningPlanRequest request,
                                               Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return service.createCleaningPlan(settlementId, request);
    }

    @PutMapping("/cleaning-plans/{id}")
    public CleaningPlanView updateCleaningPlan(@PathVariable UUID id,
                                               @Valid @RequestBody CleaningPlanRequest request,
                                               Authentication authentication) {
        access.requireCanManageCleaningPlan(authentication, id);
        return service.updateCleaningPlan(id, request);
    }

    @DeleteMapping("/cleaning-plans/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archiveCleaningPlan(@PathVariable UUID id, Authentication authentication) {
        access.requireCanManageCleaningPlan(authentication, id);
        service.archiveCleaningPlan(id);
    }
}
