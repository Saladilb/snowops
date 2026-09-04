#!/usr/bin/env bash
set -euo pipefail

BACKUP_DIR=${BACKUP_DIR:-./backups}
COMPOSE_FILE=${COMPOSE_FILE:-docker-compose.prod.yml}
ENV_FILE=${ENV_FILE:-.env.prod}
COMPOSE_ARGS=()
if [[ -f "$ENV_FILE" ]]; then
  COMPOSE_ARGS+=(--env-file "$ENV_FILE")
fi
COMPOSE_ARGS+=(-f "$COMPOSE_FILE")
compose() { docker compose "${COMPOSE_ARGS[@]}" "$@"; }
DB_SERVICE=${DB_SERVICE:-db}
BACKEND_SERVICE=${BACKEND_SERVICE:-backend}
DB_NAME=${POSTGRES_DB:-snowops}
DB_USER=${POSTGRES_USER:-snowops}
RETENTION_DAYS=${BACKUP_RETENTION_DAYS:-14}
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
BUNDLE="$BACKUP_DIR/snowops-$STAMP"
TMP="$BUNDLE.tmp"
LOCK_DIR="$BACKUP_DIR/.snowops-backup.lock"
BACKEND_STOPPED=false

mkdir -p "$BACKUP_DIR"
if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  echo "Another SnowOps backup is already running: $LOCK_DIR" >&2
  exit 1
fi
if [[ -e "$BUNDLE" ]]; then
  echo "Backup bundle already exists: $BUNDLE" >&2
  rmdir "$LOCK_DIR"
  exit 1
fi
rm -rf "$TMP"
mkdir -p "$TMP"
restart_backend() {
  if [[ "$BACKEND_STOPPED" == true ]]; then
    compose start "$BACKEND_SERVICE" >/dev/null 2>&1 || true
    BACKEND_STOPPED=false
  fi
}
cleanup() {
  restart_backend
  [[ -d "$TMP" ]] && rm -rf "$TMP"
  rmdir "$LOCK_DIR" 2>/dev/null || true
}
trap cleanup EXIT

MEDIA_BACKEND=$(compose exec -T "$BACKEND_SERVICE" sh -c 'printf %s "${SNOWOPS_MEDIA_STORAGE_BACKEND:-LOCAL}"')
MEDIA_PATH=$(compose exec -T "$BACKEND_SERVICE" sh -c 'printf %s "${SNOWOPS_MEDIA_STORAGE_PATH:-/var/lib/snowops/media}"')
DB_NAME=$(compose exec -T "$DB_SERVICE" sh -c 'printf %s "${POSTGRES_DB:-snowops}"')
DB_USER=$(compose exec -T "$DB_SERVICE" sh -c 'printf %s "${POSTGRES_USER:-snowops}"')
if [[ "$MEDIA_BACKEND" != LOCAL ]]; then
  echo "Media backend is $MEDIA_BACKEND. Configure and verify an external object-storage backup before using this bundle script." >&2
  exit 1
fi
if [[ -z "$MEDIA_PATH" || "$MEDIA_PATH" != /* ]]; then
  echo "Backend returned an invalid media storage path." >&2
  exit 1
fi

# A short backend stop gives one consistent database + local-media recovery point.
echo "Stopping backend for a consistent backup snapshot..."
compose stop "$BACKEND_SERVICE"
BACKEND_STOPPED=true

echo "Creating PostgreSQL dump..."
compose exec -T "$DB_SERVICE" pg_dump -U "$DB_USER" -d "$DB_NAME" -Fc > "$TMP/database.dump"
test -s "$TMP/database.dump"
compose exec -T "$DB_SERVICE" pg_restore --list < "$TMP/database.dump" >/dev/null

echo "Creating immutable media archive..."
compose run --rm --no-deps -T --entrypoint sh "$BACKEND_SERVICE" \
  -c 'set -eu; cd "$1"; if find . -type l -print -quit | grep -q .; then echo "Media storage contains symbolic links; refusing unsafe backup." >&2; exit 1; fi; tar -czf - .' \
  sh "$MEDIA_PATH" > "$TMP/media.tar.gz"
test -s "$TMP/media.tar.gz"
tar -tzf "$TMP/media.tar.gz" >/dev/null

restart_backend
compose up -d --wait --wait-timeout 180 "$BACKEND_SERVICE" >/dev/null

cat > "$TMP/manifest.env" <<MANIFEST
SNOWOPS_BACKUP_FORMAT=1
CREATED_AT_UTC=$STAMP
DATABASE_NAME=$DB_NAME
DATABASE_SERVICE=$DB_SERVICE
MEDIA_SERVICE=$BACKEND_SERVICE
MEDIA_PATH=$MEDIA_PATH
MEDIA_BACKEND=$MEDIA_BACKEND
CONSISTENCY_MODE=BACKEND_STOPPED
MANIFEST
(
  cd "$TMP"
  sha256sum database.dump media.tar.gz manifest.env > SHA256SUMS
  sha256sum -c SHA256SUMS
)
COMPOSE_FILE="$COMPOSE_FILE" ENV_FILE="$ENV_FILE" DB_SERVICE="$DB_SERVICE" BACKEND_SERVICE="$BACKEND_SERVICE" \
  "$(dirname "$0")/verify-backup.sh" "$TMP"
mv "$TMP" "$BUNDLE"
"$(dirname "$0")/upload-backup-offsite.sh" "$BUNDLE"

if [[ "$RETENTION_DAYS" =~ ^[0-9]+$ ]] && (( RETENTION_DAYS > 0 )); then
  find "$BACKUP_DIR" -mindepth 1 -maxdepth 1 -type d -name 'snowops-*' -mtime "+$RETENTION_DAYS" -print -exec rm -rf {} +
fi

rmdir "$LOCK_DIR"
trap - EXIT
echo "Backup bundle written: $BUNDLE"
