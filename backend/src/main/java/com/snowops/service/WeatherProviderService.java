package com.snowops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.WeatherEventType;
import com.snowops.common.DomainEnums.WeatherSource;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.Settlement;
import com.snowops.model.WeatherEvent;
import com.snowops.web.ApiModels.WeatherEventView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class WeatherProviderService {
    private static final String PROVIDER = "OPEN_METEO";
    private final SnowOpsRepository repository;
    private final ApiMapper mapper;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final HttpClient client;
    private final String endpoint;
    private final boolean enabled;
    private final int pastDays;
    private final double minSnowfallCm;
    private final TransactionTemplate readTransaction;
    private final TransactionTemplate writeTransaction;

    public WeatherProviderService(SnowOpsRepository repository,
                                  ApiMapper mapper,
                                  AuditService audit,
                                  ObjectMapper objectMapper,
                                  @Value("${snowops.weather.open-meteo.endpoint:https://api.open-meteo.com/v1/forecast}") String endpoint,
                                  @Value("${snowops.weather.open-meteo.enabled:false}") boolean enabled,
                                  @Value("${snowops.weather.open-meteo.past-days:2}") int pastDays,
                                  @Value("${snowops.weather.open-meteo.min-snowfall-cm:0.1}") double minSnowfallCm,
                                  @Value("${snowops.weather.open-meteo.timeout-seconds:20}") int timeoutSeconds,
                                  PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.mapper = mapper;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.enabled = enabled;
        this.pastDays = Math.max(1, Math.min(7, pastDays));
        this.minSnowfallCm = Math.max(0, minSnowfallCm);
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(Math.max(3, timeoutSeconds))).build();
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
        this.writeTransaction = new TransactionTemplate(transactionManager);
    }

    public WeatherEventView importRecent(UUID settlementId, String username) {
        if (!enabled) {
            throw DomainException.conflict("WEATHER_PROVIDER_DISABLED",
                "Автоматический погодный провайдер отключён в конфигурации.");
        }
        SettlementTarget target = readTransaction.execute(status -> {
            Settlement settlement = repository.require(Settlement.class, settlementId);
            return new SettlementTarget(settlement.getMapCenterLat(), settlement.getMapCenterLon());
        });
        if (target == null) {
            throw DomainException.notFound("SETTLEMENT_NOT_FOUND", "Посёлок не найден.");
        }

        // External HTTP is intentionally executed without an open database transaction.
        // A slow provider must not hold a JDBC connection or settlement row lock.
        String raw = fetch(target);
        ProviderEvent providerEvent = parse(raw);
        String eventKey = sha256(settlementId + "|" + providerEvent.type() + "|" + providerEvent.startedAt()
            + "|" + providerEvent.endedAt());
        WeatherEventView result = writeTransaction.execute(status -> persist(
            settlementId, providerEvent, eventKey, raw, username));
        if (result == null) {
            throw DomainException.internal("WEATHER_PROVIDER_PERSIST_FAILED",
                "Не удалось сохранить погодное событие.", null);
        }
        return result;
    }

    private WeatherEventView persist(UUID settlementId, ProviderEvent providerEvent,
                                     String eventKey, String raw, String username) {
        Settlement settlement = repository.requireSettlementForUpdate(settlementId);
        WeatherEvent existing = repository.weatherEventByProviderKey(settlementId, PROVIDER, eventKey).orElse(null);
        if (existing != null) return mapper.weather(existing);

        WeatherEvent event = new WeatherEvent();
        event.setSettlement(settlement);
        event.setType(providerEvent.type());
        event.setSource(WeatherSource.WEATHER_API);
        event.setStartedAt(providerEvent.startedAt());
        event.setEndedAt(providerEvent.endedAt());
        event.setFactText(providerEvent.factText());
        event.setSnowDepthCm(providerEvent.snowfallCm());
        event.setPrecipitationMm(providerEvent.precipitationMm());
        event.setTemperatureC(providerEvent.temperatureC());
        event.setWindMps(providerEvent.windMps());
        event.setComment("Автоматически импортировано из Open-Meteo; перед использованием в спорном расчёте проверьте локальные условия.");
        event.setProviderName(PROVIDER);
        event.setProviderEventKey(eventKey);
        event.setProviderObservedAt(Instant.now());
        event.setRawPayloadSha256(sha256(raw));
        repository.save(event);
        audit.settlement(settlement, AuditEventType.WEATHER_EVENT_CREATED, actor(username), "ADMIN",
            "Автоматически импортировано погодное событие " + event.getType() + " за " + event.getStartedAt());
        return mapper.weather(event);
    }

    private String fetch(SettlementTarget settlement) {
        try {
            String query = "latitude=" + settlement.mapCenterLat()
                + "&longitude=" + settlement.mapCenterLon()
                + "&hourly=temperature_2m,precipitation,snowfall,weather_code,wind_speed_10m"
                + "&past_days=" + pastDays + "&forecast_days=1&timezone=UTC&wind_speed_unit=ms";
            URI uri = URI.create(endpoint + (endpoint.contains("?") ? "&" : "?")
                + URLEncoder.encode(query, StandardCharsets.UTF_8).replace("%26", "&").replace("%3D", "="));
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json").header("User-Agent", "SnowOps/0.2")
                .GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Weather provider returned HTTP " + response.statusCode());
            }
            if (response.body() == null || response.body().length() > 2_000_000) {
                throw new IllegalStateException("Weather provider response is empty or too large");
            }
            return response.body();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw DomainException.internal("WEATHER_PROVIDER_INTERRUPTED", "Запрос к погодному провайдеру прерван.", exception);
        } catch (Exception exception) {
            throw DomainException.internal("WEATHER_PROVIDER_FAILED", "Не удалось получить погодные данные.", exception);
        }
    }

    private ProviderEvent parse(String raw) {
        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode hourly = root.path("hourly");
            JsonNode times = hourly.path("time");
            JsonNode snowfall = hourly.path("snowfall");
            JsonNode precipitation = hourly.path("precipitation");
            JsonNode temperatures = hourly.path("temperature_2m");
            JsonNode winds = hourly.path("wind_speed_10m");
            JsonNode codes = hourly.path("weather_code");
            if (!times.isArray() || times.size() == 0) {
                throw DomainException.conflict("WEATHER_PROVIDER_NO_DATA", "Провайдер не вернул почасовые данные.");
            }
            Instant now = Instant.now();
            List<Hour> qualifying = new ArrayList<>();
            for (int index = 0; index < times.size(); index++) {
                Instant at = parseInstant(times.path(index).asText());
                if (at.isAfter(now.plus(Duration.ofHours(1))) || at.isBefore(now.minus(Duration.ofDays(pastDays + 1L)))) continue;
                double snow = number(snowfall, index);
                double precip = number(precipitation, index);
                double temp = nullableNumber(temperatures, index, Double.NaN);
                int code = (int) number(codes, index);
                boolean snowCode = (code >= 71 && code <= 77) || code == 85 || code == 86;
                boolean freezingPrecipitation = precip > 0 && Double.isFinite(temp) && temp <= 0.5;
                if (snow >= minSnowfallCm || snowCode || freezingPrecipitation) {
                    qualifying.add(new Hour(at, snow, precip, temp, nullableNumber(winds, index, Double.NaN), code));
                }
            }
            if (qualifying.isEmpty()) {
                throw DomainException.conflict("WEATHER_PROVIDER_NO_WINTER_EVENT",
                    "За выбранное окно провайдер не обнаружил снег или замерзающие осадки.");
            }
            Instant startedAt = qualifying.get(0).at();
            Instant endedAt = qualifying.get(qualifying.size() - 1).at().plus(Duration.ofHours(1));
            double snow = qualifying.stream().mapToDouble(Hour::snowfallCm).sum();
            double precip = qualifying.stream().mapToDouble(Hour::precipitationMm).sum();
            double temp = qualifying.stream().filter(hour -> Double.isFinite(hour.temperatureC()))
                .mapToDouble(Hour::temperatureC).average().orElse(Double.NaN);
            double wind = qualifying.stream().filter(hour -> Double.isFinite(hour.windMps()))
                .mapToDouble(Hour::windMps).max().orElse(Double.NaN);
            int maxCode = qualifying.stream().mapToInt(Hour::weatherCode).max().orElse(0);
            WeatherEventType type = classify(snow, precip, temp, wind, maxCode);
            String fact = "Open-Meteo: часов=" + qualifying.size() + ", снег=" + round(snow)
                + " см, осадки=" + round(precip) + " мм, средняя температура=" + value(temp)
                + " °C, максимальный ветер=" + value(wind) + " м/с.";
            return new ProviderEvent(type, startedAt, endedAt, round(snow), round(precip),
                Double.isFinite(temp) ? round(temp) : null, Double.isFinite(wind) ? round(wind) : null, fact);
        } catch (DomainException exception) {
            throw exception;
        } catch (Exception exception) {
            throw DomainException.internal("WEATHER_PROVIDER_PARSE_FAILED", "Не удалось разобрать ответ погодного провайдера.", exception);
        }
    }

    private WeatherEventType classify(double snowfall, double precipitation, double temperature, double wind, int code) {
        if (Double.isFinite(wind) && wind >= 10 && snowfall >= minSnowfallCm) return WeatherEventType.BLIZZARD;
        if (snowfall >= 3 || code == 86) return WeatherEventType.HEAVY_SNOWFALL;
        if (snowfall >= minSnowfallCm || (code >= 71 && code <= 77) || code == 85) return WeatherEventType.SNOWFALL;
        if (precipitation > 0 && Double.isFinite(temperature) && temperature <= 0.5) return WeatherEventType.ICE_RAIN;
        return WeatherEventType.OTHER;
    }

    private Instant parseInstant(String value) {
        try { return Instant.parse(value); }
        catch (DateTimeParseException ignored) { return LocalDateTime.parse(value).toInstant(ZoneOffset.UTC); }
    }

    private double number(JsonNode array, int index) { return nullableNumber(array, index, 0); }
    private double nullableNumber(JsonNode array, int index, double fallback) {
        JsonNode value = array.path(index);
        return value.isNumber() ? value.asDouble() : fallback;
    }
    private double round(double value) { return Math.round(value * 10.0) / 10.0; }
    private String value(double value) { return Double.isFinite(value) ? String.valueOf(round(value)) : "нет данных"; }
    private String actor(String username) { return username == null || username.isBlank() ? "admin" : username; }
    private String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private record Hour(Instant at, double snowfallCm, double precipitationMm, double temperatureC,
                        double windMps, int weatherCode) {}
    private record SettlementTarget(double mapCenterLat, double mapCenterLon) {}

    private record ProviderEvent(WeatherEventType type, Instant startedAt, Instant endedAt,
                                 Double snowfallCm, Double precipitationMm, Double temperatureC,
                                 Double windMps, String factText) {}
}
