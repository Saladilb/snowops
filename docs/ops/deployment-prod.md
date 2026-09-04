# Production deployment outline

## Files

- `.env.prod.example` — copy to `.env.prod` and replace every placeholder.
- `docker-compose.prod.yml` — PostGIS, Redis, backend, frontend, TLS nginx and maintenance certbot.
- `deploy/nginx/default.conf.template` — HTTPS edge and ACME challenge routing.
- `scripts/tls-init.sh`, `scripts/tls-renew.sh` — first certificate issuance and renewal/reload validation.
- `scripts/backup-snowops.sh`, `scripts/verify-backup.sh`, `scripts/restore-snowops.sh` — verified database + local-media recovery bundles.
- `deploy/systemd/snowops-backup.*`, `deploy/systemd/snowops-tls-renew.*` — scheduled backup and certificate maintenance.
- `docker-compose.observability.yml` and `deploy/monitoring/` — Prometheus alerts and Grafana pilot dashboard.

Production recovery is Linux-only. The legacy non-atomic `restore-snowops.ps1` intentionally fails closed.

## First deploy

```bash
cp .env.prod.example .env.prod
mkdir -p deploy/secrets
printf '%s' 'replace-with-a-unique-16-plus-character-password' > deploy/secrets/admin-password
printf '%s' 'replace-with-a-separate-32-plus-character-metrics-token' > deploy/secrets/metrics-token
chmod 600 .env.prod deploy/secrets/admin-password deploy/secrets/metrics-token
# edit .env.prod: release version/commit/source SHA, immutable image digests, domain, database password and independent secrets
SOURCE_ARCHIVE=/absolute/path/to/snowops_fixed_v42.zip ENV_FILE=.env.prod ./scripts/verify-production-release.sh
./scripts/tls-init.sh
docker compose --env-file .env.prod -f docker-compose.prod.yml up -d --no-build --wait
```

Historical migrations create a demo administrator for local development. In production the backend reads the mounted `SNOWOPS_ADMIN_PASSWORD_FILE`, replaces only that unsafe active admin password with a delegating bcrypt hash, and then fails startup if any active noop/demo password remains. Existing safe accounts are never overwritten.

## Telegram pairing

Для клиентского flow «Первый снегопад» задайте три независимые production-переменные: `SNOWOPS_TELEGRAM_BOT_TOKEN`, `SNOWOPS_TELEGRAM_BOT_USERNAME` и `SNOWOPS_TELEGRAM_WEBHOOK_SECRET`. После HTTPS-запуска зарегистрируйте у Telegram webhook на `https://<SNOWOPS_DOMAIN>/api/integrations/telegram/webhook` с тем же secret token. Ручной `chat_id` для pairing-flow не требуется; председатель связывает чат одноразовой deep-link из SnowOps. Перед пилотом отдельно подтвердите фактическую доставку сообщения и повторное нажатие ссылки.

Для автоматического предложения дорог включите `SNOWOPS_OSM_ENABLED=true`. Этот режим обращается к настроенному Overpass endpoint; перед пилотом проверьте его доступность и лимиты. При отключённом OSM остаются GeoJSON-импорт и ручное построение дорог.

## Configuration contract

Production Compose explicitly passes every supported tunable `SNOWOPS_*` property and contains no build directives. Application images must be produced, tested, scanned and identified before deployment; production startup never rebuilds source. The checked-in `.env.prod.example` is the deployment contract; do not add an application setting without adding its Compose passthrough, example and static contract.

The following controls are intentionally fixed in production:

- secure driver cookies;
- signed telemetry for trusted sources;
- forwarded-address handling behind the bundled nginx proxy;
- disabled simulated route, OpenAPI and Swagger;
- container-internal media storage path;
- locked npm dependency graph and fail-closed startup secret checks.

`SNOWOPS_DOMAIN` configures the TLS virtual host. `SNOWOPS_FRONTEND_ORIGIN` configures CORS and generated links. `SNOWOPS_IDEMPOTENCY_ENCRYPTION_SECRET` is independent from driver/report/telemetry secrets and encrypts persisted command responses, including any replayable bootstrap link.

## Certificates

Initial public ACME issuance:

```bash
ENV_FILE=.env.prod ./scripts/tls-init.sh
```

Renewal, nginx syntax validation, reload and expiry-window check:

```bash
ENV_FILE=.env.prod ./scripts/tls-renew.sh
```

Install and enable the included systemd service/timer for twice-daily checks. A renewal run fails when the certificate remains inside `SNOWOPS_TLS_ALERT_SECONDS`, allowing the service manager/monitoring system to alert.

## Backups and restore

Production backup requires a configured encrypted off-host S3-compatible target by default:

```bash
ENV_FILE=.env.prod BACKUP_DIR=/var/backups/snowops ./scripts/backup-snowops.sh
bundle=$(find /var/backups/snowops -mindepth 1 -maxdepth 1 -type d -name 'snowops-*' | sort | tail -1)
ENV_FILE=.env.prod ./scripts/verify-backup.sh "$bundle"
```

The backup script briefly stops only backend writes, creates one database + local-media recovery point, rejects unsafe media links/paths, verifies local checksums, uploads with server-side encryption, downloads each remote object and verifies its SHA-256 before reporting success.

If application media uses S3 rather than the local volume, this bundle script refuses to pretend it captured media. Configure and test a separate versioned object-storage backup policy.

Atomic destructive restore:

```bash
CONFIRM_RESTORE=RESTORE ENV_FILE=.env.prod ./scripts/restore-snowops.sh "$bundle"
```

Restore builds and validates a staged database and staged media tree, stops writes, swaps both halves, waits for readiness and restores both old halves on any cutover failure. Old recovery copies are removed only after health succeeds.


Destructive recovery rehearsal for a disposable production-like contour:

```bash
CONFIRM_REHEARSAL=DESTROY_AND_RESTORE ENV_FILE=.env.prod \
  BACKUP_DIR=/var/backups/snowops-rehearsal ./scripts/restore-rehearsal.sh
```

The rehearsal records logical database and media fingerprints, deliberately diverges both halves, restores the bundle and requires exact fingerprint equality. Never run it against a live client contour.

Install the included backup service/timer under `/etc/systemd/system`, keep the project at `/opt/snowops`, and ensure the `snowops` account can access Docker, `/var/backups/snowops` and the configured off-host credentials.

## Observability

```bash
docker compose --env-file .env.prod \
  -f docker-compose.prod.yml \
  -f docker-compose.observability.yml up -d
```

Prometheus scrapes backend on the internal network using the dedicated token from `SNOWOPS_METRICS_TOKEN_FILE`; backend itself returns `401` without that token, while public nginx additionally returns `404` for `/actuator/prometheus`. `SYSTEM_ADMIN` can inspect `/api/admin/system/diagnostics`. Для фактической доставки добавьте `docker-compose.alerting.yml` и защищённый `deploy/secrets/alertmanager.yml`; пример находится в `deploy/monitoring/alertmanager.example.yml`.

### Доставка алертов

Базовый observability compose хранит правила и dashboard, но не отправляет уведомления наружу. Для реальной доставки:

```bash
mkdir -p deploy/secrets
cp deploy/monitoring/alertmanager.example.yml deploy/secrets/alertmanager.yml
chmod 600 deploy/secrets/alertmanager.yml
# настроить реальный webhook/receiver
docker compose --env-file .env.prod \
  -f docker-compose.prod.yml \
  -f docker-compose.observability.yml \
  -f docker-compose.alerting.yml up -d
```

Не запускайте `docker-compose.alerting.yml` с примерным URL. Конфигурация Alertmanager является secret-файлом и не должна попадать в Git/ZIP с реальными токенами.
