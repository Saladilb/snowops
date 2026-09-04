# SnowOps

SnowOps — система постановки, подтверждения и публикации зимней уборки территорий: от ИЖС/КП и УК до небольших муниципальных контуров.

Основная доказательная цепочка:

> погодное основание → решение о выезде → водительский GPS → покрытие улиц → рабочее время → расчётная сумма → проверка → публичный отчёт.

SnowOps не является ERP посёлка. В продукт намеренно не входят платежи жителей, голосования, общий чат, пропуска, бухгалтерия и реестр собственников.

## Текущий статус

Текущая кодовая база — **Recovered Pre-MVP candidate v44**. Каноническое описание состояния, границ и release gate находится в [`docs/CURRENT_STATE.md`](docs/CURRENT_STATE.md).

До отдельного pre-MVP gate проект улучшается крупными архитектурными, продуктовыми, security, GPS/offline и UX-проходами без промежуточных сборок, замеров и полевых поездок. Весь накопленный verification debt закрывается один раз непосредственно перед собранным MVP.

## Первый клиентский сценарий

Новый объект открывается не в технической панели, а в мастере **«Первый снегопад»**:

1. подтвердить дороги территории;
2. автоматически собрать минимальные план, технику и сезон;
3. подключить Telegram председателя одной deep-link;
4. отправить водителю одноразовую ссылку;
5. получить первый TEST-результат и опубликовать его жителям;
6. после подтверждения ценности перейти в сезонный режим.

Сложные recovery, DLQ, финансовые и эксплуатационные функции сохраняются, но не перегружают основной пользовательский путь.

## Что входит в пилотное ядро

- посёлки, дороги, приоритеты и зимние планы;
- подрядчики, техника, тарифы и погодные основания;
- жизненный цикл выезда `PLANNED → ACTIVE ↔ PAUSED → COMPLETED → REVIEWED → PUBLISHED`;
- одноразовая водительская ссылка с обменом bootstrap-токена на HttpOnly-cookie;
- браузерный GPS, IndexedDB-буфер, UUID/SHA-256 пакетов и проверяемые серверные квитанции;
- offline-пауза и offline-завершение без завышения рабочего времени;
- PostGIS-привязка к дорогам, осторожная оценка покрытия и ручные решения по спорным сегментам;
- расчётная, заявленная и утверждённая суммы;
- неизменяемая история review, публикаций и исправляющих ревизий;
- публичная карта без сырого GPS и персональных данных;
- pilot dashboard, Prometheus/Grafana, системная диагностика и продуктовый scorecard;
- проверяемый backup/restore и production TLS-контур.

- серверный карантин непринятых GPS/media/lifecycle recovery-пакетов с подписью, bundle v5 с GPS JSONL и медиа без Base64, retention, re-import и object storage;
- настройки Telegram/webhook по посёлку с encrypted destinations, категориями, изолированным at-least-once outbox, best-effort отзывом и retention;
- обязательный сезон для каждой операции, неизменяемый close snapshot, компенсирующие корректировки закрытого сезона и вычисляемая readiness первого посёлка;
Расширенные операции, материалы, инциденты, финансовые споры и медиа сохранены в кодовой базе, но в режиме `PILOT_CORE` не перегружают основной интерфейс.

## Стек

- Java 17, Spring Boot 4.1, Spring Security, Spring Data JPA;
- PostgreSQL 17 + PostGIS, Flyway;
- Redis для rate limiting и вспомогательной координации;
- React 18, TypeScript, Vite, React Router, Leaflet;
- nginx, Docker Compose, Prometheus, Grafana и опциональный Alertmanager.

## Локальный запуск

Требуется Docker Desktop или Docker Engine с Compose.

```bash
cp .env.example .env
docker compose up --build --wait
```

После старта:

- приложение: `http://localhost:8080`;
- публичное демо: `http://localhost:8080/p/lesnoy-bereg`;
- backend: `http://localhost:8081`;
- Swagger для demo system-admin: `http://localhost:8080/swagger-ui.html`;
- readiness: `http://localhost:8080/actuator/health/readiness`.

Demo-вход:

```text
admin / snowops-demo
```

Demo-пароль и профиль `demo` запрещены production-конфигурацией.

## Автоматическая проверка

Полный локальный gate при доступных Docker и registry:

```bash
./scripts/verify-all.sh
```

Windows:

```powershell
./scripts/verify-all.ps1
```

Отдельно:

```bash
python scripts/static_contracts.py
cd backend && ./mvnw -B verify
cd ../frontend && npm ci --no-audit --no-fund && npm test && npm run lint && npm run build
```

GitHub Actions дополнительно:

- строит backend/frontend images один раз;
- сканирует исходники, секреты, конфигурации и те же контейнерные образы;
- формирует backend/frontend SBOM;
- использует неизменные image IDs в demo и production-like acceptance;
- выполняет API smoke/QA;
- выполняет desktop/mobile browser checks и полный водительский offline lifecycle;
- репетирует backup и атомарный restore;
- валидирует immutable release manifest и application-level защиту метрик.

## Production

Начальная установка и восстановление:

- [`docs/ops/deployment-prod.md`](docs/ops/deployment-prod.md)
- [`docs/ops/production-runbook.md`](docs/ops/production-runbook.md)

Работа первого готового MVP-пилота:

- [`docs/ops/pilot-runbook.md`](docs/ops/pilot-runbook.md)
- [`docs/ops/rbac-setup.md`](docs/ops/rbac-setup.md)

Production deployment сначала проходит `SOURCE_ARCHIVE=/absolute/path/to/snowops_fixed_v44_recovered.zip ENV_FILE=.env.prod ./scripts/verify-production-release.sh`; production Compose не собирает исходники и принимает только явно заданные image references. Admin password задаётся файлом `deploy/secrets/admin-password`, а Prometheus использует отдельный `deploy/secrets/metrics-token`; приложение безопасно заменяет только исторический demo credential при первом production-старте. Ручное изменение хеша непосредственно в базе не требуется.

## Наблюдаемость и алерты

Базовые Prometheus/Grafana:

```bash
docker compose --env-file .env.prod \
  -f docker-compose.prod.yml \
  -f docker-compose.observability.yml up -d
```

Реальная доставка алертов:

```bash
cp deploy/monitoring/alertmanager.example.yml deploy/secrets/alertmanager.yml
# заменить webhook/receiver и ограничить права файла
docker compose --env-file .env.prod \
  -f docker-compose.prod.yml \
  -f docker-compose.observability.yml \
  -f docker-compose.alerting.yml up -d
```

## Документация

- [`docs/CURRENT_STATE.md`](docs/CURRENT_STATE.md) — текущее состояние и оставшиеся границы;
- [`docs/ops/`](docs/ops) — эксплуатация;
- [`docs/legal/`](docs/legal) — шаблоны, требующие проверки под юрисдикцию клиента;
- [`docs/sales/`](docs/sales) — discovery и пилотный оффер;
- [`docs/history/README.md`](docs/history/README.md) — назначение исторических отчётов hardening.
