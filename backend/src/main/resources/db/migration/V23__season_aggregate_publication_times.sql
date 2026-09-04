ALTER TABLE season_aggregates
    ADD COLUMN first_published_at timestamptz,
    ADD COLUMN last_published_at timestamptz;
