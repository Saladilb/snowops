package com.snowops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snowops.common.DomainException;
import com.snowops.common.GeoSupport;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.Settlement;
import com.snowops.web.ApiModels.OsmCoordinate;
import com.snowops.web.ApiModels.OsmRoadCandidate;
import com.snowops.web.ApiModels.OsmRoadPreview;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
public class OsmRoadPreviewService {
    private final SnowOpsRepository repository;
    private final ObjectMapper mapper;
    private final HttpClient client;
    private final String endpoint;
    private final boolean enabled;
    private final int maxCandidates;

    public OsmRoadPreviewService(SnowOpsRepository repository,
                                 ObjectMapper mapper,
                                 @Value("${snowops.osm.overpass.endpoint:https://overpass-api.de/api/interpreter}") String endpoint,
                                 @Value("${snowops.osm.overpass.enabled:false}") boolean enabled,
                                 @Value("${snowops.osm.overpass.max-candidates:300}") int maxCandidates,
                                 @Value("${snowops.osm.overpass.timeout-seconds:30}") int timeoutSeconds) {
        this.repository = repository;
        this.mapper = mapper;
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.enabled = enabled;
        this.maxCandidates = Math.max(1, Math.min(1000, maxCandidates));
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(Math.max(3, timeoutSeconds))).build();
    }

    public OsmRoadPreview preview(UUID settlementId, int requestedRadiusMeters) {
        if (!enabled) {
            throw DomainException.conflict("OSM_IMPORT_DISABLED", "Предпросмотр OSM отключён в конфигурации.");
        }
        Settlement settlement = repository.require(Settlement.class, settlementId);
        int radius = Math.max(100, Math.min(10_000, requestedRadiusMeters));
        String query = "[out:json][timeout:25];way(around:" + radius + ','
            + settlement.getMapCenterLat() + ',' + settlement.getMapCenterLon()
            + ")[\"highway\"][\"highway\"!~\"footway|path|cycleway|steps|pedestrian|bridleway\"];out geom tags;";
        JsonNode response = fetch(query);
        List<OsmRoadCandidate> candidates = new ArrayList<>();
        for (JsonNode element : response.path("elements")) {
            if (!"way".equals(element.path("type").asText()) || !element.path("geometry").isArray()) continue;
            List<OsmCoordinate> coordinates = new ArrayList<>();
            List<GeoSupport.LatLon> points = new ArrayList<>();
            for (JsonNode point : element.path("geometry")) {
                double lat = point.path("lat").asDouble(Double.NaN);
                double lon = point.path("lon").asDouble(Double.NaN);
                if (!Double.isFinite(lat) || !Double.isFinite(lon)) continue;
                coordinates.add(new OsmCoordinate(lon, lat));
                points.add(new GeoSupport.LatLon(lat, lon));
            }
            if (coordinates.size() < 2) continue;
            String highway = element.path("tags").path("highway").asText("road");
            String name = element.path("tags").path("name").asText();
            if (name == null || name.isBlank()) name = element.path("tags").path("ref").asText("OSM way " + element.path("id").asLong());
            double length = GeoSupport.lengthMeters(GeoSupport.lineString(points));
            candidates.add(new OsmRoadCandidate(element.path("id").asLong(), trim(name, 255), highway,
                Math.round(length * 10.0) / 10.0, List.copyOf(coordinates)));
        }
        candidates.sort(Comparator.comparing(OsmRoadCandidate::name).thenComparingLong(OsmRoadCandidate::osmWayId));
        boolean truncated = candidates.size() > maxCandidates;
        if (truncated) candidates = new ArrayList<>(candidates.subList(0, maxCandidates));
        return new OsmRoadPreview(radius, candidates.size(), truncated, List.copyOf(candidates));
    }

    private JsonNode fetch(String query) {
        try {
            String body = "data=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(40))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json").header("User-Agent", "SnowOps/0.2")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Overpass returned HTTP " + response.statusCode());
            }
            if (response.body() == null || response.body().length() > 12_000_000) {
                throw new IllegalStateException("Overpass response is empty or too large");
            }
            return mapper.readTree(response.body());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw DomainException.internal("OSM_PREVIEW_INTERRUPTED", "Запрос к OSM прерван.", exception);
        } catch (Exception exception) {
            throw DomainException.internal("OSM_PREVIEW_FAILED", "Не удалось получить дороги из OSM.", exception);
        }
    }

    private String trim(String value, int max) { return value.length() <= max ? value : value.substring(0, max); }
}
