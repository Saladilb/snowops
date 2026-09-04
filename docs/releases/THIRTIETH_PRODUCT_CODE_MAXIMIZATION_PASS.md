# SnowOps v30 — Product & Code Maximization pass

## Goal

Улучшить продукт и кодовую базу максимально возможным статическим комплексным проходом без Codex, сборок, тестовых запусков, Docker/PostGIS/browser execution и performance measurements. Никакие локальные source-проверки этого прохода не объявляются runtime evidence.

## Architecture

- `OperationsService` сокращён до application facade.
- Добавлены `OperationCatalogService`, `OperationResourceService`, `OperationFinanceService` и `OperationViewMapper`.
- Создание выезда вынесено в `WorkSessionCreationService`; lifecycle-сервис сохраняет стабильный внешний API.
- `TrackingRepository` сокращён до facade; неизменённые SQL-методы распределены между `TrackingPauseRepository`, `GpsIngestionRepository`, `CoverageWorkRepository` и `CoverageQueryRepository`.
- Для старых unit fixtures сохранены совместимые constructors, чтобы отложенный gate не ломался только из-за декомпозиции.
- Frontend types и административные формы разделены по предметным модулям с сохранением прежних barrel-imports.
- Review формы, coverage override и report lifecycle вынесены из `SessionDetailPage` в самостоятельные компоненты.

## Driver/offline UX

- Media capture вынесен в `useDriverMediaCapture`.
- Online status и Wake Lock вынесены в hooks.
- Preflight теперь разделяет blockers и warnings и запрашивает persistent browser storage.
- Показываются размер, возраст и заполнение GPS-буфера, media queue и свободное место.
- Добавлена ручная синхронизация.
- Завершённый экран больше не скрывает оставшиеся на телефоне GPS/медиа.
- Реакция на online/offline стала событийной, а не одноразовым чтением `navigator.onLine`.

## Administrator UX

- Страница операций получила фильтр `рабочие / требуют внимания / все`.
- Добавлен attention panel по погоде, технике, review, инцидентам, спорам, SLA и бюджету.
- Серверная сводка операции расширена активными выездами, завершёнными выездами без review и открытыми финансовыми спорами; фильтр внимания больше не теряет эти случаи.
- Формы создания операции, материала и инцидента блокируют повторную отправку и показывают явные ошибки.
- Большой `AdminForms.tsx` заменён небольшими компонентами по отдельным задачам.

## Security and availability

- Production default изменён на `TIERED_FAIL_SECURE`.
- Чувствительные buckets fail closed при отказе Redis; driver/public operational traffic получает более строгий локальный предел.
- Критичность rate-limit больше не выводится из имени bucket; контроллер использует явные `checkStrict`/`checkOperational`.
- Contractor list использует общий authenticated username resolver.

## Release construction

- Каноническая версия: `30`, semantic version: `0.30.0`.
- Release identity централизована в `ReleaseIdentity`.
- Preflight принимает только полный 40/64-hex commit.
- При переданном source archive сверяется его фактический SHA-256.
- Manifest v2 включает runtime file hashes и SHA-256 sidecar.
- CI contract создаёт реальный source ZIP, а не называет hash TAR-архива ZIP-хешем.

## Verification status

Runtime/build/test evidence в этом проходе намеренно не получалось. Обязательный долг зафиксирован в `docs/PRE_MVP_VERIFICATION_DEBT.md` и должен быть закрыт одним pre-MVP gate.
