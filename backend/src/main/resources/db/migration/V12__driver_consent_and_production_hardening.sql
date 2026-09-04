ALTER TABLE work_sessions
    ADD COLUMN driver_consent_accepted_at timestamptz,
    ADD COLUMN driver_consent_name varchar(255),
    ADD COLUMN driver_consent_text_version varchar(40),
    ADD COLUMN driver_consent_remote_addr varchar(64);

CREATE INDEX idx_work_sessions_driver_consent ON work_sessions(driver_consent_accepted_at);
