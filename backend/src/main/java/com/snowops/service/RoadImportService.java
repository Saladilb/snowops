package com.snowops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.RoadPriority;
import com.snowops.common.DomainException;
import com.snowops.common.GeoSupport;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.RoadSegment;
import com.snowops.model.Settlement;
import com.snowops.web.ApiModels.RoadSegmentView;
import org.locationtech.jts.geom.LineString;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class RoadImportService {
    private final SnowOpsRepository repository;
    private final ApiMapper mapper;
    private final AuditService auditService;
    private final int maxFeatures;
    private final int maxCoordinatesPerRoad;

    public RoadImportService(SnowOpsRepository repository,
                             ApiMapper mapper,
                             AuditService auditService,
                             @Value("${snowops.geojson.max-features:500}") int maxFeatures,
                             @Value("${snowops.geojson.max-coordinates-per-road:10000}") int maxCoordinatesPerRoad) {
        this.repository = repository;
        this.mapper = mapper;
        this.auditService = auditService;
        this.maxFeatures = maxFeatures;
        this.maxCoordinatesPerRoad = maxCoordinatesPerRoad;
    }

    @Transactional
    public List<RoadSegmentView> importRoads(UUID settlementId, JsonNode payload, String username) {
        Settlement settlement = repository.require(Settlement.class, settlementId);
        JsonNode features = "FeatureCollection".equals(payload.path("type").asText())
            ? payload.path("features") : null;
        if (features == null || !features.isArray()) {
            throw DomainException.badRequest("GEOJSON_FEATURE_COLLECTION_REQUIRED",
                "Нужен GeoJSON FeatureCollection с геометриями LineString или MultiLineString.");
        }
        if (features.size() > maxFeatures) {
            throw DomainException.badRequest("GEOJSON_FEATURE_LIMIT",
                "За один импорт допускается не более " + maxFeatures + " объектов GeoJSON.");
        }

        List<RoadSegmentView> imported = new ArrayList<>();
        int index = 1;
        for (JsonNode feature : features) {
            JsonNode geometry = feature.path("geometry");
            JsonNode properties = feature.path("properties");
            String type = geometry.path("type").asText();
            if ("LineString".equals(type)) {
                imported.add(createRoad(settlement, properties, geometry.path("coordinates"), index++));
            } else if ("MultiLineString".equals(type)) {
                JsonNode lines = geometry.path("coordinates");
                if (!lines.isArray()) {
                    throw DomainException.badRequest("GEOJSON_MULTILINE_INVALID", "MultiLineString содержит некорректный массив координат.");
                }
                for (JsonNode line : lines) {
                    imported.add(createRoad(settlement, properties, line, index++));
                }
            }
        }
        if (imported.isEmpty()) {
            throw DomainException.badRequest("GEOJSON_NO_ROADS", "GeoJSON не содержит дорожных линий, пригодных для импорта.");
        }
        auditService.settlement(settlement, AuditEventType.ROADS_IMPORTED, actor(username), "ADMIN",
            "Импортировано дорожных сегментов: " + imported.size());
        return imported;
    }

    private RoadSegmentView createRoad(Settlement settlement, JsonNode properties, JsonNode coordinates, int index) {
        if (!coordinates.isArray() || coordinates.size() < 2) {
            throw DomainException.badRequest("GEOJSON_ROAD_TOO_SHORT", "Импортируемая дорога должна содержать минимум две координаты.");
        }
        if (coordinates.size() > maxCoordinatesPerRoad) {
            throw DomainException.badRequest("GEOJSON_COORDINATE_LIMIT",
                "Одна дорожная линия содержит больше " + maxCoordinatesPerRoad + " координат.");
        }

        List<GeoSupport.LatLon> points = new ArrayList<>();
        for (JsonNode item : coordinates) {
            if (!item.isArray() || item.size() < 2 || !item.get(0).isNumber() || !item.get(1).isNumber()) {
                throw DomainException.badRequest("GEOJSON_COORDINATE_INVALID", "Координата GeoJSON должна иметь числовой вид [долгота, широта].");
            }
            double lon = item.get(0).asDouble();
            double lat = item.get(1).asDouble();
            if (!Double.isFinite(lat) || !Double.isFinite(lon) || lat < -90 || lat > 90 || lon < -180 || lon > 180) {
                throw DomainException.badRequest("GEOJSON_COORDINATE_OUT_OF_RANGE", "Координата GeoJSON находится вне допустимого диапазона.");
            }
            points.add(new GeoSupport.LatLon(lat, lon));
        }

        LineString geometry = GeoSupport.lineString(points);
        RoadSegment road = new RoadSegment();
        road.setSettlement(settlement);
        String name = firstText(properties, "name", "Название", "road", "ref");
        road.setName(name == null || name.isBlank() ? "Импортированный проезд " + index : truncate(name.trim(), 255));
        road.setGeometry(geometry);
        road.setLengthMeters(GeoSupport.lengthMeters(geometry));
        road.setPriority(RoadPriority.RESIDENTIAL);
        road.setWinterActive(true);
        road.setNotes("Импортировано из GeoJSON. Проверьте имя, приоритет и зимний статус перед пилотом.");
        repository.save(road);
        return mapper.road(road);
    }

    private String firstText(JsonNode node, String... names) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        for (String name : names) {
            JsonNode value = node.get(name);
            if (value != null && !value.isNull() && value.isValueNode()) {
                String text = value.asText();
                if (text != null && !text.isBlank()) return text;
            }
        }
        return null;
    }

    private String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "admin" : username;
    }
}
