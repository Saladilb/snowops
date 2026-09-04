ALTER TABLE weather_events
    ADD COLUMN IF NOT EXISTS provider_name varchar(80),
    ADD COLUMN IF NOT EXISTS provider_event_key varchar(128),
    ADD COLUMN IF NOT EXISTS provider_observed_at timestamptz,
    ADD COLUMN IF NOT EXISTS raw_payload_sha256 varchar(64);

CREATE UNIQUE INDEX IF NOT EXISTS uq_weather_events_provider_key
    ON weather_events(settlement_id, provider_name, provider_event_key)
    WHERE provider_name IS NOT NULL AND provider_event_key IS NOT NULL;
