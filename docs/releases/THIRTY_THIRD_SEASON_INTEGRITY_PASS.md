# SnowOps v33 — Season Integrity, Notification Isolation & Recovery Completion

## Цель прохода

Закрыть подтверждённые дефекты v32 без расширения продукта новыми доменами: внесезонные операции, TEST в публичной экономике, зависимость бизнес-команд от webhook/DNS, изменяемые итоги закрытого сезона, большие recovery blobs в PostgreSQL и ложноположительную readiness.

## Реализовано

### Сезоны

- каждая операция получает активный сезон;
- `season_budget_id` обязателен и неизменяем;
- legacy-операции проходят fail-closed mapping;
- пересекающиеся периоды запрещены БД;
- закрытие фиксирует immutable snapshot;
- активные агрегаты считают только REAL;
- публичная история исключает TEST.

### Уведомления

- `notification_events` отделяет бизнес-событие от конкретного получателя;
- fan-out и remote delivery выполняются фоновыми worker-ами;
- повреждённый target создаёт failed delivery, но не откатывает бизнес-команду;
- target-bound deliveries можно отозвать;
- retry использует актуальный encrypted snapshot;
- webhook требует tenant HMAC-secret.

### Recovery

- raw recovery хранится в object/media storage в потоково зашифрованном формате;
- metadata, digest, provenance и retention остаются в PostgreSQL;
- формат v3 подписан driver-session HMAC;
- v2 обозначается как непроверенный импорт;
- добавлены legal hold и автоматическая очистка;
- source, decision и purge metadata защищены DB trigger.

### Readiness

- viewer получает только разрешённый read-only блок;
- проверяется непустой активный план;
- проверяется совместимая машина, подрядчик и действующий тариф;
- тестовый выезд требует accepted GPS, закрытую синхронизацию, road scope и покрытие.

## Migration V46

V46 добавляет обязательную сезонную связь, close snapshot, exclusion constraint периодов, notification intent queue, target-bound outbox, recovery object-storage metadata, provenance, retention и усиленные triggers.

Upgrade останавливается, если legacy-операцию нельзя однозначно связать с сезоном.

## Граница доказательства

В рамках v33 не выполнялись Maven/npm build/test, Flyway/PostGIS, Docker, browser/mobile, performance или Codex. Эти пункты входят в единый pre-MVP verification gate и не считаются выполненными по наличию исходников.
