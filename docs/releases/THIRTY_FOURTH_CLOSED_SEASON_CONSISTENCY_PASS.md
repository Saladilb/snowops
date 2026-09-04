# SnowOps v34 — Closed-Season Consistency, Recovery Durability & Notification Lifecycle

## Цель прохода

Закрыть оставшиеся несогласованности v33 без добавления новых продуктовых доменов: поздние публикации вне календарного окна, гонки закрытия сезона с дочерними изменениями, отсутствие корректирующей модели закрытого сезона, тяжёлый мобильный recovery и неограниченная история уведомлений.

## Реализовано

### Закрытый сезон

- сезонный агрегат определяется обязательным `season_budget_id`, а не датой публикации;
- все мутации операций, выездов, расчётов, покрытий, отчётов и evidence синхронизируются с закрытием сезона через общую DB-lock boundary;
- автоматические retention-переходы отчётов и evidence разрешены отдельно и не открывают ручное редактирование;
- close snapshot остаётся неизменяемым;
- исправления после закрытия записываются отдельными signed compensating entries с возможностью единственной обратной записи;
- публичная и административная экономика отдельно показывает исходный итог, корректировки и эффективный итог;
- закрытие блокируется незавершёнными инцидентами, спорами, evidence, recovery и материалами без цены.

### Recovery durability

- новый bundle v4 хранит GPS/command manifest и исходные media blobs без Base64;
- медиа хешируются по потоку, без загрузки всего файла в единый `ArrayBuffer`;
- сервер проверяет manifest, число объектов, безопасные заголовки, digest каждого media section и HMAC driver-session;
- purged content можно восстановить явным re-import с новой content revision;
- нерешённый quarantine не удаляется автоматическим retention;
- source metadata, решение, purge и restore transitions защищены миграционными инвариантами.

### Notification lifecycle

- delivery имеет явное состояние `SENDING` и lease recovery;
- disable/update target выполняет best-effort cancellation ожидающих и уже claimed доставок;
- remote delivery остаётся честно at-least-once;
- payload неуспешных доставок редактируется после support window, а terminal deliveries/events очищаются ограниченными batch-операциями;
- redacted delivery нельзя вернуть в очередь;
- интерфейс объясняет at-least-once и best-effort revocation semantics.

### Архитектура и UX

- readiness page разделена на панели сезонов, уведомлений и recovery;
- закрытый сезон показывает provenance мигрированного snapshot;
- recovery и notification DTO расширены lifecycle/revision metadata;
- migration head обновлён до V47, release identity — до `34 / 0.34.0`.

## Граница доказательства

В v34 не выполнялись Maven/npm build/test, Flyway/PostGIS, Docker, browser/mobile, performance или Codex. Эти пункты входят в единый pre-MVP verification gate и не считаются выполненными по наличию исходников.
