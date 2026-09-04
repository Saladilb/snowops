INSERT INTO organizations (
    id, name, type, contact_name, contact_email
) VALUES (
    '00000000-0000-0000-0000-000000000001', 'ТСН «Лесной Берег»', 'TSN', 'Анна Морозова', 'admin@lesnoy-bereg.example'
);

INSERT INTO settlements (
    id, organization_id, name, address_text, region, city_or_district, timezone,
    map_center_lat, map_center_lon, map_zoom, public_slug, public_enabled, homes_count
) VALUES (
    '00000000-0000-0000-0000-000000000010',
    '00000000-0000-0000-0000-000000000001',
    'Лесной Берег', 'Московская область, демонстрационный посёлок', 'Московская область',
    'Истринский городской округ', 'Europe/Moscow', 55.9148, 36.8556, 16,
    'lesnoy-bereg', true, 120
);

WITH roads(id, name, wkt, priority, winter_active, notes) AS (
    VALUES
    ('10000000-0000-0000-0000-000000000001'::uuid, 'Центральный въезд', 'LINESTRING(36.8498 55.9132,36.8522 55.9142,36.8550 55.9148)', 'CRITICAL', true, 'Аварийный доступ и въезд'),
    ('10000000-0000-0000-0000-000000000002'::uuid, 'Главная улица', 'LINESTRING(36.8550 55.9148,36.8582 55.9156,36.8610 55.9163)', 'MAIN', true, 'Первый приоритет'),
    ('10000000-0000-0000-0000-000000000003'::uuid, 'Берёзовая улица', 'LINESTRING(36.8522 55.9142,36.8534 55.9160,36.8540 55.9172)', 'RESIDENTIAL', true, null),
    ('10000000-0000-0000-0000-000000000004'::uuid, 'Сосновая улица', 'LINESTRING(36.8550 55.9148,36.8558 55.9166,36.8562 55.9178)', 'RESIDENTIAL', true, null),
    ('10000000-0000-0000-0000-000000000005'::uuid, 'Лесная улица', 'LINESTRING(36.8582 55.9156,36.8588 55.9171,36.8594 55.9182)', 'RESIDENTIAL', true, null),
    ('10000000-0000-0000-0000-000000000006'::uuid, 'Озёрная улица', 'LINESTRING(36.8534 55.9160,36.8558 55.9166,36.8588 55.9171)', 'RESIDENTIAL', true, null),
    ('10000000-0000-0000-0000-000000000007'::uuid, 'Северный проезд', 'LINESTRING(36.8540 55.9172,36.8562 55.9178,36.8594 55.9182)', 'SECONDARY', true, null),
    ('10000000-0000-0000-0000-000000000008'::uuid, 'Тупик №1', 'LINESTRING(36.8534 55.9160,36.8519 55.9168)', 'SECONDARY', true, 'Узкий разворот'),
    ('10000000-0000-0000-0000-000000000009'::uuid, 'Тупик №2', 'LINESTRING(36.8558 55.9166,36.8549 55.9180)', 'ON_DEMAND', true, 'По заявке ответственного'),
    ('10000000-0000-0000-0000-000000000010'::uuid, 'Тупик №3', 'LINESTRING(36.8588 55.9171,36.8610 55.9177)', 'SECONDARY', true, 'Часто мешают припаркованные машины'),
    ('10000000-0000-0000-0000-000000000011'::uuid, 'Хозяйственный проезд', 'LINESTRING(36.8610 55.9163,36.8627 55.9153)', 'ON_DEMAND', true, null),
    ('10000000-0000-0000-0000-000000000012'::uuid, 'Летняя зона', 'LINESTRING(36.8594 55.9182,36.8613 55.9190)', 'DO_NOT_CLEAN', false, 'Не входит в обычный зимний выезд')
)
INSERT INTO road_segments (id, settlement_id, name, geometry, length_meters, priority, winter_active, notes)
SELECT id, '00000000-0000-0000-0000-000000000010', name,
       ST_GeomFromText(wkt, 4326), ST_Length(ST_GeomFromText(wkt, 4326)::geography),
       priority, winter_active, notes
FROM roads;

INSERT INTO contractors (
    id, organization_id, name, contact_name, phone, default_hourly_rate_kopecks, min_billable_minutes
) VALUES (
    '20000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001',
    'ИП Снегов', 'Иван Снегов', '+7 900 000-00-00', 300000, 120
);

INSERT INTO vehicles (
    id, contractor_id, settlement_id, name, type, plate_number, gps_source_type, active
) VALUES (
    '21000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001',
    '00000000-0000-0000-0000-000000000010', 'МТЗ-82 с отвалом', 'TRACTOR', 'А000АА 50', 'PHONE_WEB', true
);

INSERT INTO weather_events (
    id, settlement_id, type, source, started_at, forecast_text, fact_text, snow_depth_cm, temperature_c, comment
) VALUES (
    '30000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000010',
    'SNOWFALL', 'MANUAL', now() - interval '2 hours', 'Снег в течение дня',
    'Снегопад, прирост около 9 см', 9, -7, 'Демонстрационное погодное событие'
);

INSERT INTO cleaning_plans (
    id, settlement_id, name, description, active
) VALUES (
    '40000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000010',
    'Базовый зимний план', 'Въезд → главная → жилые улицы → второстепенные участки', true
);

INSERT INTO cleaning_plan_segments (plan_id, road_segment_id, order_index, required, target_level)
SELECT '40000000-0000-0000-0000-000000000001', id,
       row_number() OVER (ORDER BY CASE priority WHEN 'CRITICAL' THEN 1 WHEN 'MAIN' THEN 2 WHEN 'RESIDENTIAL' THEN 3 ELSE 4 END, name),
       priority IN ('CRITICAL', 'MAIN', 'RESIDENTIAL'),
       CASE WHEN priority IN ('CRITICAL', 'MAIN') THEN 'MUST_CLEAN' WHEN priority = 'RESIDENTIAL' THEN 'SHOULD_CLEAN' ELSE 'OPTIONAL' END
FROM road_segments
WHERE settlement_id = '00000000-0000-0000-0000-000000000010' AND winter_active = true;

INSERT INTO work_sessions (
    id, settlement_id, weather_event_id, cleaning_plan_id, contractor_id, vehicle_id,
    driver_name, status, reason, hourly_rate_kopecks, min_billable_minutes,
    planned_comment, public_comment, created_by_username
) VALUES (
    '50000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000010',
    '30000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001',
    '20000000-0000-0000-0000-000000000001', '21000000-0000-0000-0000-000000000001',
    'Демо-водитель', 'PLANNED', 'Снегопад: требуется очистить въезд, главную и жилые улицы',
    300000, 120, 'Демонстрационный выезд — можно открыть водительскую ссылку и запустить маршрут.',
    'Техника готовится к выезду по базовому зимнему плану.', 'seed'
);
