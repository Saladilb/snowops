INSERT INTO work_sessions (
    id, settlement_id, weather_event_id, cleaning_plan_id, contractor_id, vehicle_id,
    driver_name, status, reason, started_at, ended_at, hourly_rate_kopecks, min_billable_minutes,
    driver_comment, admin_comment, public_comment, created_by_username, created_at, updated_at
) VALUES (
    '50000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000010',
    '30000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001',
    '20000000-0000-0000-0000-000000000001', '21000000-0000-0000-0000-000000000001',
    'Иван Снегов', 'PUBLISHED', 'Снегопад и перемёты на въезде',
    now() - interval '1 day 3 hours 20 minutes', now() - interval '1 day', 300000, 120,
    'Тупик №3 частично заблокирован автомобилем.', 'GPS подтверждает проход по основным дорогам.',
    'Въезд, главная дорога и жилые улицы пройдены. Тупик №3 требует повторной проверки.',
    'seed', now() - interval '1 day 4 hours', now() - interval '1 day'
);

WITH points(recorded_offset, lon, lat, speed) AS (
    VALUES
    (0, 36.8498, 55.9132, 2.2), (900, 36.8522, 55.9142, 2.8), (1800, 36.8550, 55.9148, 3.1),
    (2700, 36.8582, 55.9156, 3.0), (3600, 36.8610, 55.9163, 2.4),
    (4500, 36.8582, 55.9156, 2.7), (5400, 36.8588, 55.9171, 2.0), (6300, 36.8594, 55.9182, 2.1),
    (7200, 36.8562, 55.9178, 2.4), (8100, 36.8558, 55.9166, 2.2), (9000, 36.8550, 55.9148, 2.8),
    (9900, 36.8534, 55.9160, 2.0), (10800, 36.8540, 55.9172, 2.1), (11700, 36.8522, 55.9142, 2.6),
    (12000, 36.8498, 55.9132, 1.4)
)
INSERT INTO gps_points (work_session_id, vehicle_id, recorded_at, position, accuracy_m, speed_mps, source)
SELECT '50000000-0000-0000-0000-000000000002', '21000000-0000-0000-0000-000000000001',
       now() - interval '1 day 3 hours 20 minutes' + make_interval(secs => recorded_offset),
       ST_SetSRID(ST_MakePoint(lon, lat), 4326), 8, speed, 'BROWSER'
FROM points;

INSERT INTO segment_coverages (
    work_session_id, road_segment_id, coverage_status, coverage_percent,
    first_seen_at, last_seen_at, gps_points_count, evidence_score, notes, calculated_at
)
SELECT '50000000-0000-0000-0000-000000000002', id,
       CASE
           WHEN name = 'Тупик №3' THEN 'DISPUTED'
           WHEN priority = 'ON_DEMAND' THEN 'NOT_COVERED'
           WHEN priority = 'SECONDARY' THEN 'PARTIALLY_COVERED'
           ELSE 'COVERED'
       END,
       CASE
           WHEN name = 'Центральный въезд' THEN 100
           WHEN name = 'Главная улица' THEN 72
           WHEN priority = 'RESIDENTIAL' THEN 78
           WHEN name = 'Тупик №3' THEN 38
           WHEN priority = 'SECONDARY' THEN 55
           ELSE 0
       END,
       now() - interval '1 day 3 hours', now() - interval '1 day 20 minutes',
       CASE WHEN priority = 'ON_DEMAND' THEN 0 ELSE 6 END,
       CASE WHEN priority = 'ON_DEMAND' THEN 0 ELSE 84 END,
       CASE WHEN name = 'Тупик №3' THEN 'Частичный проход; припаркованный автомобиль.' ELSE null END,
       now() - interval '1 day'
FROM road_segments
WHERE settlement_id = '00000000-0000-0000-0000-000000000010' AND winter_active = true;

INSERT INTO cost_calculations (
    work_session_id, started_at, ended_at, total_minutes, active_movement_minutes, stopped_minutes,
    billable_minutes, hourly_rate_kopecks, min_billable_minutes, calculated_amount_kopecks,
    contractor_claimed_amount_kopecks, approved_amount_kopecks, approval_status, comment
) VALUES (
    '50000000-0000-0000-0000-000000000002', now() - interval '1 day 3 hours 20 minutes', now() - interval '1 day',
    200, 180, 20, 200, 300000, 120, 1000000, 1000000, 1000000, 'APPROVED',
    'Демонстрационный расчёт: 3 ч 20 мин × 3 000 ₽/ч.'
);

INSERT INTO reports (work_session_id, type, status, title, summary, public_url, generated_at, published_at)
VALUES
('50000000-0000-0000-0000-000000000002', 'PUBLIC', 'PUBLISHED', 'Уборка — Лесной Берег',
 'Снегопад и перемёты. Пройдено 82% приоритетных дорог. Спорный участок: Тупик №3. Расчётная стоимость: 10 000 ₽.',
 '/p/lesnoy-bereg/session/50000000-0000-0000-0000-000000000002', now() - interval '1 day', now() - interval '1 day'),
('50000000-0000-0000-0000-000000000002', 'ADMIN', 'DRAFT', 'Уборка — Лесной Берег',
 'Техника работала 3 ч 20 мин, активное движение — 3 ч, простои — 20 мин. Расчётная и утверждённая сумма: 10 000 ₽.',
 null, now() - interval '1 day', null),
('50000000-0000-0000-0000-000000000002', 'CONTRACTOR', 'DRAFT', 'Уборка — Лесной Берег',
 'Маршрут и время подтверждены GPS. Утверждённая сумма: 10 000 ₽.', null, now() - interval '1 day', null);
