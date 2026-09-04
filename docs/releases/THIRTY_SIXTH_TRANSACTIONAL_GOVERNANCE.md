# SnowOps v36 — Transactional Governance

## Scope

Один крупный source-only проход закрыл три класса системных рисков, которые нельзя надёжно исправить локальными проверками интерфейса: неатомарную замену recovery content, рассинхронизацию notification target snapshot и обход второго финансового согласования дроблением сумм.

## Реализовано

### Two-phase recovery repair/re-import

- добавлены `RecoveryStorageReplacement`, repository, service и restart-safe coordinator;
- package pointer остаётся на текущей читаемой ревизии до READY новой копии;
- promotion меняет pointer и revision атомарно, а устаревший object отправляет на удаление только после commit;
- повторный import supersede-ит незавершённый replacement;
- унифицирован порядок блокировок `recovery_package → replacement`;
- retention повторно проверяет pending replacement под package lock;
- orphan GC защищает PENDING replacement objects;
- V49 устанавливает partial uniqueness и DB authorization для promotion;
- DB guard сверяет READY object, key/backend и запрещает подмену repair/restore metadata;
- pessimistic lock query не использует nullable fetch join, поэтому корректен для PostgreSQL.

### Atomic notification fan-out and immutable DLQ

- fan-out больше не переносит detached target entity между транзакциями;
- target share-lock, расшифровка snapshot и enqueue выполняются в одной транзакции;
- terminal FAILED deliveries получают явные DLQ metadata;
- ручной retry создаёт новую linked delivery и не меняет статус/полезную нагрузку исходной FAILED записи;
- replay использует текущую enabled target version и записывает actor/time/sequence;
- lock order унифицирован как `target → outbox`, а partial unique index запрещает два активных replay одной DLQ-записи;
- target update/disable не отменяет FAILED history;
- UI показывает DLQ lineage и replay counters.

### Stable actor identity and anti-splitting

- cost decisions и season adjustments сохраняют UUID пользователей;
- second approver сравнивается со first creator/approver по UUID;
- decisions сериализуются operation/season lock;
- absolute governed exposure агрегируется до принятия нового решения;
- cumulative threshold блокирует дробление корректировки на подпороговые операции;
- approval round привязан к exposure snapshot и threshold;
- административный UI показывает причину накопительного второго согласования.

## Migration

Flyway head — `V49__transactional_governance_and_dlq.sql`.

Миграция добавляет:

- `recovery_storage_replacements` и promotion constraints;
- DLQ/replay metadata для `notification_outbox` и DLQ metadata для `notification_events`;
- stable user IDs и exposure snapshot fields для `cost_calculations` и `season_adjustments`;
- новые индексы и усиленные DB triggers.

## Verification status

Выполнены только source-level проверки целостности структуры, ссылок, manifest и release identity. Не выполнялись Maven/npm builds, тесты, Flyway/PostgreSQL, Docker/PostGIS, browser/mobile, performance или Codex. Эти доказательства остаются в pre-MVP gate.
