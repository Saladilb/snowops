-- The first demo dataset used schematic straight lines that did not follow the
-- basemap. Replace it with a compact, connected road graph derived from
-- OpenStreetMap ways in Istra. The organization and settlement remain fictional.
UPDATE settlements
SET address_text = 'Московская область, г. Истра — демонстрационный контур на основе открытых карт',
    city_or_district = 'Истра (демонстрационный контур)',
    map_center_lat = 55.91620,
    map_center_lon = 36.86210,
    map_zoom = 16,
    updated_at = now()
WHERE id = '00000000-0000-0000-0000-000000000010';

WITH corrected(id, name, wkt, priority, winter_active, notes) AS (
    VALUES
    ('10000000-0000-0000-0000-000000000001'::uuid,
     'Улица Ленина — въезд',
     'LINESTRING(36.8598539 55.9146846,36.8597222 55.9141594)',
     'CRITICAL', true, 'Демонстрационная геометрия: OpenStreetMap way 1232242946'),
    ('10000000-0000-0000-0000-000000000002'::uuid,
     'Улица Ленина — центральный участок',
     'LINESTRING(36.8599763 55.9151675,36.8599445 55.9150386,36.8599063 55.9148835,36.8598654 55.9147255,36.8598539 55.9146846)',
     'MAIN', true, 'Демонстрационная геометрия: OpenStreetMap way 75078353'),
    ('10000000-0000-0000-0000-000000000003'::uuid,
     'Улица Ленина — северный участок',
     'LINESTRING(36.8602869 55.9164088,36.8602069 55.9160795,36.8601800 55.9159731,36.8601600 55.9158938,36.8600910 55.9156211,36.8600709 55.9155385,36.8600215 55.9153400,36.8599963 55.9152439,36.8599952 55.9152395,36.8599763 55.9151675)',
     'MAIN', true, 'Демонстрационная геометрия: OpenStreetMap way 75078352'),
    ('10000000-0000-0000-0000-000000000004'::uuid,
     'Улица Урицкого — южный участок',
     'LINESTRING(36.8618728 55.9145475,36.8620034 55.9149747,36.8620498 55.9151263)',
     'MAIN', true, 'Демонстрационная геометрия: OpenStreetMap way 1232242952'),
    ('10000000-0000-0000-0000-000000000005'::uuid,
     'Улица Урицкого — центральный участок',
     'LINESTRING(36.8620498 55.9151263,36.8623686 55.9162625)',
     'RESIDENTIAL', true, 'Демонстрационная геометрия: OpenStreetMap way 1232242951'),
    ('10000000-0000-0000-0000-000000000006'::uuid,
     'Улица Урицкого — северный участок',
     'LINESTRING(36.8623686 55.9162625,36.8623763 55.9163023,36.8624184 55.9165194,36.8624799 55.9167613,36.8627063 55.9176511,36.8627241 55.9177206,36.8629887 55.9187957)',
     'RESIDENTIAL', true, 'Демонстрационная геометрия: OpenStreetMap way 95487284'),
    ('10000000-0000-0000-0000-000000000007'::uuid,
     'Чеховский переулок — западный участок',
     'LINESTRING(36.8602869 55.9164088,36.8603720 55.9164036,36.8608177 55.9163743,36.8612623 55.9163393,36.8613532 55.9163331,36.8618462 55.9162996)',
     'RESIDENTIAL', true, 'Демонстрационная геометрия: OpenStreetMap way 1268785069'),
    ('10000000-0000-0000-0000-000000000008'::uuid,
     'Чеховский переулок — центральный участок',
     'LINESTRING(36.8618462 55.9162996,36.8623126 55.9162671,36.8623686 55.9162625)',
     'RESIDENTIAL', true, 'Демонстрационная геометрия: OpenStreetMap way 1268785068'),
    ('10000000-0000-0000-0000-000000000009'::uuid,
     'Чеховский переулок — восточный участок',
     'LINESTRING(36.8623686 55.9162625,36.8624400 55.9162561,36.8632103 55.9161856)',
     'SECONDARY', true, 'Демонстрационная геометрия: OpenStreetMap way 1268785067'),
    ('10000000-0000-0000-0000-000000000010'::uuid,
     'Чеховский переулок — дальний участок',
     'LINESTRING(36.8632103 55.9161856,36.8639386 55.9161242)',
     'SECONDARY', true, 'Демонстрационная геометрия: OpenStreetMap way 1268785066; возможна частичная блокировка'),
    ('10000000-0000-0000-0000-000000000011'::uuid,
     'Площадь Урицкого',
     'LINESTRING(36.8616777 55.9137886,36.8616689 55.9139613,36.8617354 55.9141384,36.8618218 55.9143855,36.8618480 55.9144550)',
     'MAIN', true, 'Демонстрационная геометрия: OpenStreetMap way 26279390'),
    ('10000000-0000-0000-0000-000000000012'::uuid,
     'Улица 15 лет Комсомола',
     'LINESTRING(36.8656123 55.9140838,36.8649619 55.9141389,36.8638654 55.9142494,36.8634537 55.9142913,36.8633358 55.9143031)',
     'DO_NOT_CLEAN', false, 'Демонстрационная геометрия: OpenStreetMap way 26279204; не входит в обычный зимний выезд')
)
UPDATE road_segments road
SET name = corrected.name,
    geometry = ST_GeomFromText(corrected.wkt, 4326),
    length_meters = ST_Length(ST_GeomFromText(corrected.wkt, 4326)::geography),
    priority = corrected.priority,
    winter_active = corrected.winter_active,
    notes = corrected.notes,
    updated_at = now()
FROM corrected
WHERE road.id = corrected.id;

WITH ordered AS (
    SELECT id,
           row_number() OVER (
               ORDER BY CASE priority
                   WHEN 'CRITICAL' THEN 1
                   WHEN 'MAIN' THEN 2
                   WHEN 'RESIDENTIAL' THEN 3
                   ELSE 4
               END, name
           ) AS order_index,
           priority
    FROM road_segments
    WHERE settlement_id = '00000000-0000-0000-0000-000000000010'
      AND winter_active = true
)
UPDATE cleaning_plan_segments segment
SET order_index = ordered.order_index,
    required = ordered.priority IN ('CRITICAL', 'MAIN', 'RESIDENTIAL'),
    target_level = CASE
        WHEN ordered.priority IN ('CRITICAL', 'MAIN') THEN 'MUST_CLEAN'
        WHEN ordered.priority = 'RESIDENTIAL' THEN 'SHOULD_CLEAN'
        ELSE 'OPTIONAL'
    END
FROM ordered
WHERE segment.plan_id = '40000000-0000-0000-0000-000000000001'
  AND segment.road_segment_id = ordered.id;

UPDATE work_sessions
SET driver_comment = 'Дальний участок Чеховского переулка частично заблокирован автомобилем.',
    admin_comment = 'GPS подтверждает проход по дорожному графу, нанесённому на открытую карту.',
    public_comment = 'Приоритетные дороги пройдены. Дальний участок Чеховского переулка требует повторной проверки.',
    updated_at = now() - interval '1 day'
WHERE id = '50000000-0000-0000-0000-000000000002';

DELETE FROM gps_points
WHERE work_session_id = '50000000-0000-0000-0000-000000000002';

WITH route AS (
    SELECT ST_GeomFromText(
        'LINESTRING(
            36.8597222 55.9141594,36.8598539 55.9146846,36.8599763 55.9151675,
            36.8600215 55.9153400,36.8600709 55.9155385,36.8601600 55.9158938,
            36.8602069 55.9160795,36.8602869 55.9164088,36.8603720 55.9164036,
            36.8608177 55.9163743,36.8613532 55.9163331,36.8618462 55.9162996,
            36.8623126 55.9162671,36.8623686 55.9162625,36.8624400 55.9162561,
            36.8632103 55.9161856,36.8639386 55.9161242,36.8632103 55.9161856,
            36.8624400 55.9162561,36.8623686 55.9162625,36.8623763 55.9163023,
            36.8624184 55.9165194,36.8624799 55.9167613,36.8627063 55.9176511,
            36.8627241 55.9177206,36.8629887 55.9187957,36.8627241 55.9177206,
            36.8627063 55.9176511,36.8624799 55.9167613,36.8624184 55.9165194,
            36.8623763 55.9163023,36.8623686 55.9162625,36.8620498 55.9151263,
            36.8620034 55.9149747,36.8618728 55.9145475,36.8618480 55.9144550,
            36.8618218 55.9143855,36.8617354 55.9141384,36.8616689 55.9139613,
            36.8616777 55.9137886
        )', 4326
    ) AS geometry
), points AS (
    SELECT step,
           ST_LineInterpolatePoint(route.geometry, step::double precision / 120.0) AS position
    FROM route, generate_series(0, 120) AS step
)
INSERT INTO gps_points (
    work_session_id, vehicle_id, recorded_at, position, accuracy_m, speed_mps, source
)
SELECT '50000000-0000-0000-0000-000000000002',
       '21000000-0000-0000-0000-000000000001',
       now() - interval '1 day 3 hours 20 minutes' + make_interval(secs => step * 100),
       position, 8, 2.4, 'BROWSER'
FROM points;

DELETE FROM segment_coverages
WHERE work_session_id = '50000000-0000-0000-0000-000000000002';

INSERT INTO segment_coverages (
    work_session_id, road_segment_id, coverage_status, coverage_percent,
    first_seen_at, last_seen_at, gps_points_count, evidence_score, notes, calculated_at
)
SELECT '50000000-0000-0000-0000-000000000002', id,
       CASE id
           WHEN '10000000-0000-0000-0000-000000000010'::uuid THEN 'DISPUTED'
           WHEN '10000000-0000-0000-0000-000000000008'::uuid THEN 'PARTIALLY_COVERED'
           WHEN '10000000-0000-0000-0000-000000000009'::uuid THEN 'PARTIALLY_COVERED'
           ELSE 'COVERED'
       END,
       CASE id
           WHEN '10000000-0000-0000-0000-000000000001'::uuid THEN 100
           WHEN '10000000-0000-0000-0000-000000000002'::uuid THEN 92
           WHEN '10000000-0000-0000-0000-000000000003'::uuid THEN 84
           WHEN '10000000-0000-0000-0000-000000000004'::uuid THEN 88
           WHEN '10000000-0000-0000-0000-000000000005'::uuid THEN 82
           WHEN '10000000-0000-0000-0000-000000000006'::uuid THEN 76
           WHEN '10000000-0000-0000-0000-000000000007'::uuid THEN 79
           WHEN '10000000-0000-0000-0000-000000000008'::uuid THEN 68
           WHEN '10000000-0000-0000-0000-000000000009'::uuid THEN 45
           WHEN '10000000-0000-0000-0000-000000000010'::uuid THEN 38
           WHEN '10000000-0000-0000-0000-000000000011'::uuid THEN 74
       END,
       now() - interval '1 day 3 hours', now() - interval '1 day 20 minutes',
       CASE WHEN priority = 'SECONDARY' THEN 9 ELSE 18 END,
       CASE WHEN priority = 'SECONDARY' THEN 62 ELSE 88 END,
       CASE WHEN id = '10000000-0000-0000-0000-000000000010'::uuid
            THEN 'Частичный проход; припаркованный автомобиль.' ELSE null END,
       now() - interval '1 day'
FROM road_segments
WHERE settlement_id = '00000000-0000-0000-0000-000000000010'
  AND winter_active = true;

UPDATE reports
SET summary = CASE type
        WHEN 'PUBLIC' THEN 'Снегопад и перемёты. Пройдено 88% приоритетных дорог. Спорный участок: дальняя часть Чеховского переулка. Расчётная стоимость: 10 000 ₽.'
        WHEN 'ADMIN' THEN 'Техника работала 3 ч 20 мин, активное движение — 3 ч, простои — 20 мин. GPS-маршрут следует демонстрационному дорожному графу. Утверждённая сумма: 10 000 ₽.'
        ELSE 'Маршрут по дорожному графу и время подтверждены GPS. Утверждённая сумма: 10 000 ₽.'
    END
WHERE work_session_id = '50000000-0000-0000-0000-000000000002';
