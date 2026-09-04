CREATE UNIQUE INDEX uk_gps_points_session_recorded
    ON gps_points(work_session_id, recorded_at);
