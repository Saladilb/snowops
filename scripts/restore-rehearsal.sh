#!/usr/bin/env bash
set -euo pipefail

[[ ${CONFIRM_REHEARSAL:-} == DESTROY_AND_RESTORE ]] || {
  echo "Set CONFIRM_REHEARSAL=DESTROY_AND_RESTORE. This test mutates the live test contour before restoring it." >&2
  exit 2
}

COMPOSE_FILE=${COMPOSE_FILE:-docker-compose.prod.yml}
ENV_FILE=${ENV_FILE:-.env.prod}
BACKUP_DIR=${BACKUP_DIR:-./backups}
DB_SERVICE=${DB_SERVICE:-db}
BACKEND_SERVICE=${BACKEND_SERVICE:-backend}
COMPOSE_ARGS=()
[[ -f "$ENV_FILE" ]] && COMPOSE_ARGS+=(--env-file "$ENV_FILE")
COMPOSE_ARGS+=(-f "$COMPOSE_FILE")
compose() { docker compose "${COMPOSE_ARGS[@]}" "$@"; }

DB_NAME=$(compose exec -T "$DB_SERVICE" sh -c 'printf %s "${POSTGRES_DB:-snowops}"')
DB_USER=$(compose exec -T "$DB_SERVICE" sh -c 'printf %s "${POSTGRES_USER:-snowops}"')
MEDIA_PATH=$(compose exec -T "$BACKEND_SERVICE" sh -c 'printf %s "${SNOWOPS_MEDIA_STORAGE_PATH:-/var/lib/snowops/media}"')
[[ "$DB_NAME" =~ ^[A-Za-z0-9_]+$ && "$DB_USER" =~ ^[A-Za-z0-9_]+$ && "$MEDIA_PATH" == /* ]] || {
  echo "Unsafe rehearsal configuration." >&2; exit 1;
}

logical_db_fingerprint() {
  compose exec -T "$DB_SERVICE" pg_dump -U "$DB_USER" -d "$DB_NAME" \
    --data-only --no-owner --no-privileges --column-inserts \
    | sed -e '/^--/d' -e '/^$/d' \
    | LC_ALL=C sort \
    | sha256sum | awk '{print $1}'
}

media_fingerprint() {
  compose run --rm --no-deps -T --entrypoint sh "$BACKEND_SERVICE" -c '
    set -eu; root=$1; cd "$root"
    find . -type f -print0 | LC_ALL=C sort -z | xargs -0 -r sha256sum
  ' sh "$MEDIA_PATH" | sha256sum | awk '{print $1}'
}

mkdir -p "$BACKUP_DIR"
before_db=$(logical_db_fingerprint)
before_media=$(media_fingerprint)
BACKUP_DIR="$BACKUP_DIR" COMPOSE_FILE="$COMPOSE_FILE" ENV_FILE="$ENV_FILE" \
  DB_SERVICE="$DB_SERVICE" BACKEND_SERVICE="$BACKEND_SERVICE" ./scripts/backup-snowops.sh
bundle=$(find "$BACKUP_DIR" -mindepth 1 -maxdepth 1 -type d -name 'snowops-*' | sort | tail -1)
[[ -n "$bundle" ]]
COMPOSE_FILE="$COMPOSE_FILE" ENV_FILE="$ENV_FILE" DB_SERVICE="$DB_SERVICE" BACKEND_SERVICE="$BACKEND_SERVICE" ./scripts/verify-backup.sh "$bundle"

# Deliberately diverge both recovery halves. A correct restore must erase both markers.
compose exec -T "$DB_SERVICE" psql -v ON_ERROR_STOP=1 -U "$DB_USER" -d "$DB_NAME" <<'SQL'
CREATE TABLE restore_rehearsal_destroy_marker(created_at timestamptz NOT NULL DEFAULT now());
INSERT INTO restore_rehearsal_destroy_marker DEFAULT VALUES;
SQL
compose run --rm --no-deps -T --entrypoint sh "$BACKEND_SERVICE" -c \
  'set -eu; printf destroyed > "$1/.restore-rehearsal-destroy-marker"' sh "$MEDIA_PATH"

destroyed_db=$(logical_db_fingerprint)
destroyed_media=$(media_fingerprint)
[[ "$destroyed_db" != "$before_db" ]] || { echo "Database mutation was not observable." >&2; exit 1; }
[[ "$destroyed_media" != "$before_media" ]] || { echo "Media mutation was not observable." >&2; exit 1; }

CONFIRM_RESTORE=RESTORE COMPOSE_FILE="$COMPOSE_FILE" ENV_FILE="$ENV_FILE" \
  DB_SERVICE="$DB_SERVICE" BACKEND_SERVICE="$BACKEND_SERVICE" ./scripts/restore-snowops.sh "$bundle"

after_db=$(logical_db_fingerprint)
after_media=$(media_fingerprint)
[[ "$after_db" == "$before_db" ]] || { echo "Database fingerprint differs after restore." >&2; exit 1; }
[[ "$after_media" == "$before_media" ]] || { echo "Media fingerprint differs after restore." >&2; exit 1; }
compose exec -T "$DB_SERVICE" psql -v ON_ERROR_STOP=1 -U "$DB_USER" -d "$DB_NAME" \
  -Atc "SELECT to_regclass('public.restore_rehearsal_destroy_marker') IS NULL" | grep -qx t
compose run --rm --no-deps -T --entrypoint sh "$BACKEND_SERVICE" -c \
  'test ! -e "$1/.restore-rehearsal-destroy-marker"' sh "$MEDIA_PATH"

cat > "$bundle/RESTORE_REHEARSAL.env" <<EVIDENCE
RESTORE_REHEARSAL_STATUS=PASS
DATABASE_FINGERPRINT=$after_db
MEDIA_FINGERPRINT=$after_media
VERIFIED_AT_UTC=$(date -u +%Y%m%dT%H%M%SZ)
EVIDENCE
printf 'Destructive restore rehearsal: PASS (%s)\n' "$bundle"
