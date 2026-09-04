package com.snowops.model;

import com.snowops.common.DomainEnums.WeatherEventType;
import com.snowops.common.DomainEnums.WeatherSource;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

@Entity
@Table(name = "weather_events")
@Getter
@Setter
@NoArgsConstructor
public class WeatherEvent extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", nullable = false)
    private Settlement settlement;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private WeatherEventType type;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private WeatherSource source;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt;
    @Column(name = "ended_at")
    private Instant endedAt;
    @Column(name = "forecast_text", length = 2000)
    private String forecastText;
    @Column(name = "fact_text", length = 2000)
    private String factText;
    @Column(name = "snow_depth_cm")
    private Double snowDepthCm;
    @Column(name = "precipitation_mm")
    private Double precipitationMm;
    @Column(name = "temperature_c")
    private Double temperatureC;
    @Column(name = "wind_mps")
    private Double windMps;
    @Column(length = 2000)
    private String comment;
    @Column(name = "provider_name", length = 80)
    private String providerName;
    @Column(name = "provider_event_key", length = 128)
    private String providerEventKey;
    @Column(name = "provider_observed_at")
    private Instant providerObservedAt;
    @Column(name = "raw_payload_sha256", length = 64)
    private String rawPayloadSha256;
    @Version
    @Column(nullable = false)
    private long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
