\set ON_ERROR_STOP on
\timing on

SELECT now() AT TIME ZONE 'UTC' AS captured_at_utc,
       (SELECT count(*) FROM settlements) AS settlements,
       (SELECT count(*) FROM road_segments WHERE archived_at IS NULL) AS active_roads,
       (SELECT count(*) FROM work_sessions) AS work_sessions,
       (SELECT count(*) FROM gps_points) AS gps_points,
       (SELECT count(*) FROM work_session_road_scope) AS scoped_roads;

-- Actual closest-road shape used by TrackingRepository. The query remains valid
-- with an empty demo dataset and captures the chosen geography index plan.
EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)
WITH probe AS (
    SELECT id AS settlement_id, map_center_lat AS lat, map_center_lon AS lon
    FROM settlements ORDER BY created_at NULLS LAST, id LIMIT 1
)
SELECT r.id
FROM probe p
JOIN road_segments r ON r.settlement_id=p.settlement_id
WHERE r.archived_at IS NULL
  AND ST_DWithin(
      r.geometry::geography,
      ST_SetSRID(ST_MakePoint(p.lon,p.lat),4326)::geography,
      80
  )
ORDER BY ST_Distance(
    r.geometry::geography,
    ST_SetSRID(ST_MakePoint(p.lon,p.lat),4326)::geography
)
LIMIT 1;

-- Actual coverage-candidate join shape. It records plan/buffer evidence without
-- inventing a performance PASS threshold for shared CI hardware.
EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)
WITH target AS (
    SELECT work_session_id, road_segment_id
    FROM work_session_road_scope
    ORDER BY created_at NULLS LAST, work_session_id, road_segment_id
    LIMIT 1
)
SELECT ST_LineLocatePoint(s.geometry_snapshot, p.position), p.recorded_at,
       p.accuracy_m, COALESCE(p.derived_speed_mps,p.speed_mps),
       p.quality_status, p.assignment_ambiguous, p.trust_level
FROM target t
JOIN work_session_road_scope s
  ON s.work_session_id=t.work_session_id AND s.road_segment_id=t.road_segment_id
JOIN work_sessions ws ON ws.id=s.work_session_id
JOIN gps_points p ON p.work_session_id=s.work_session_id
WHERE ws.started_at IS NOT NULL
  AND p.recorded_at >= ws.started_at
  AND (ws.ended_at IS NULL OR p.recorded_at <= ws.ended_at)
  AND p.assigned_road_segment_id=s.road_segment_id
  AND p.quality_status IN ('ACCEPTED','SUSPICIOUS')
  AND ST_DWithin(s.geometry_snapshot::geography,p.position::geography,80)
  AND (p.accuracy_m IS NULL OR p.accuracy_m <= 60)
  AND NOT EXISTS (
      SELECT 1 FROM work_session_pauses pause
      WHERE pause.work_session_id=p.work_session_id
        AND p.recorded_at >= pause.started_at
        AND (pause.ended_at IS NULL OR p.recorded_at <= pause.ended_at)
  )
ORDER BY p.recorded_at;
