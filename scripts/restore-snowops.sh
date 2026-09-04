#!/usr/bin/env bash
set -euo pipefail
if [[ $# -ne 1 ]]; then echo "Usage: $0 ./backups/snowops-YYYYMMDDTHHMMSSZ" >&2; exit 2; fi
BUNDLE=$(realpath "$1")
COMPOSE_FILE=${COMPOSE_FILE:-docker-compose.prod.yml}
ENV_FILE=${ENV_FILE:-.env.prod}
COMPOSE_ARGS=()
[[ -f "$ENV_FILE" ]] && COMPOSE_ARGS+=(--env-file "$ENV_FILE")
COMPOSE_ARGS+=(-f "$COMPOSE_FILE")
compose() { docker compose "${COMPOSE_ARGS[@]}" "$@"; }
DB_SERVICE=${DB_SERVICE:-db}
BACKEND_SERVICE=${BACKEND_SERVICE:-backend}
STAMP=$(date -u +%Y%m%dT%H%M%SZ)

COMPOSE_FILE="$COMPOSE_FILE" ENV_FILE="$ENV_FILE" DB_SERVICE="$DB_SERVICE" BACKEND_SERVICE="$BACKEND_SERVICE" \
  "$(dirname "$0")/verify-backup.sh" "$BUNDLE"
[[ ${CONFIRM_RESTORE:-} == RESTORE ]] || { echo "Set CONFIRM_RESTORE=RESTORE to continue." >&2; exit 2; }

MEDIA_PATH=$(awk -F= '$1 == "MEDIA_PATH" { print substr($0, index($0, "=") + 1) }' "$BUNDLE/manifest.env")
[[ "$MEDIA_PATH" == /* ]] || { echo "Backup manifest contains an invalid media path." >&2; exit 1; }
DB_NAME=$(compose exec -T "$DB_SERVICE" sh -c 'printf %s "${POSTGRES_DB:-snowops}"')
DB_USER=$(compose exec -T "$DB_SERVICE" sh -c 'printf %s "${POSTGRES_USER:-snowops}"')
[[ "$DB_NAME" =~ ^[A-Za-z0-9_]+$ && "$DB_USER" =~ ^[A-Za-z0-9_]+$ ]] || {
  echo "Unsafe PostgreSQL identifier." >&2; exit 1;
}
STAGE_DB="${DB_NAME}_restore_${STAMP//[^0-9A-Za-z]/_}"
OLD_DB="${DB_NAME}_before_${STAMP//[^0-9A-Za-z]/_}"
FAILED_DB="${DB_NAME}_failed_${STAMP//[^0-9A-Za-z]/_}"
MEDIA_STAGE=".restore-stage-$STAMP"
MEDIA_OLD=".restore-previous-$STAMP"
DB_SWAP_STARTED=false
DB_SWAPPED=false
MEDIA_SWAP_STARTED=false
MEDIA_SWAPPED=false
BACKEND_STOPPED=false

sql_admin() { compose exec -T "$DB_SERVICE" psql -v ON_ERROR_STOP=1 -U "$DB_USER" -d postgres "$@"; }
cleanup_stage() {
  compose exec -T "$DB_SERVICE" dropdb -U "$DB_USER" --if-exists "$STAGE_DB" >/dev/null 2>&1 || true
  compose run --rm --no-deps -T --entrypoint sh "$BACKEND_SERVICE" -c '
    root=$1; stage=$2; [ -d "$root/$stage" ] && rm -rf "$root/$stage" || true
  ' sh "$MEDIA_PATH" "$MEDIA_STAGE" >/dev/null 2>&1 || true
}
rollback() {
  set +e
  if [[ "$BACKEND_STOPPED" == false ]]; then compose stop "$BACKEND_SERVICE" >/dev/null 2>&1; BACKEND_STOPPED=true; fi
  if [[ "$MEDIA_SWAP_STARTED" == true ]]; then
    compose run --rm --no-deps -T --entrypoint sh "$BACKEND_SERVICE" -c '
      set -eu; root=$1; old=$2; failed=".restore-failed-'"$STAMP"'"
      if [ -d "$root/$old" ]; then
        rm -rf "$root/$failed"; mkdir -p "$root/$failed"
        find "$root" -mindepth 1 -maxdepth 1 ! -name "$old" ! -name "$failed" -exec mv -t "$root/$failed" -- {} +
        find "$root/$old" -mindepth 1 -maxdepth 1 -exec mv -t "$root" -- {} +
        rmdir "$root/$old"; rm -rf "$root/$failed"
      fi
    ' sh "$MEDIA_PATH" "$MEDIA_OLD" >/dev/null 2>&1
  fi
  if [[ "$DB_SWAP_STARTED" == true ]]; then
    sql_admin -c "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname IN ('$DB_NAME', '$OLD_DB', '$FAILED_DB') AND pid <> pg_backend_pid();" >/dev/null 2>&1
    if [[ $(sql_admin -Atc "SELECT count(*) FROM pg_database WHERE datname = '$OLD_DB'") == 1 ]]; then
      if [[ $(sql_admin -Atc "SELECT count(*) FROM pg_database WHERE datname = '$DB_NAME'") == 1 ]]; then
        sql_admin -c "ALTER DATABASE \"$DB_NAME\" RENAME TO \"$FAILED_DB\";" >/dev/null 2>&1
      fi
      sql_admin -c "ALTER DATABASE \"$OLD_DB\" RENAME TO \"$DB_NAME\";" >/dev/null 2>&1
    fi
    if [[ $(sql_admin -Atc "SELECT count(*) FROM pg_database WHERE datname = '$FAILED_DB'") == 1 ]]; then
      sql_admin -c "DROP DATABASE \"$FAILED_DB\";" >/dev/null 2>&1
    fi
  fi
  compose start "$BACKEND_SERVICE" >/dev/null 2>&1 || true
  set -e
}
fail_handler() {
  code=$?
  echo "Restore failed; rolling back database and media." >&2
  rollback
  cleanup_stage
  exit "$code"
}
trap fail_handler ERR INT TERM

# Build and validate both replacement halves before touching the live state.
echo "Preparing staged database..."
compose exec -T "$DB_SERVICE" dropdb -U "$DB_USER" --if-exists "$STAGE_DB" >/dev/null
compose exec -T "$DB_SERVICE" createdb -U "$DB_USER" -O "$DB_USER" "$STAGE_DB"
compose exec -T "$DB_SERVICE" pg_restore -U "$DB_USER" -d "$STAGE_DB" \
  --no-owner --no-privileges --single-transaction --exit-on-error < "$BUNDLE/database.dump"
compose exec -T "$DB_SERVICE" psql -v ON_ERROR_STOP=1 -U "$DB_USER" -d "$STAGE_DB" \
  -c "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1" >/dev/null

echo "Preparing staged media..."
compose run --rm --no-deps -T --entrypoint sh "$BACKEND_SERVICE" -c '
  set -eu; root=$1; stage=$2
  rm -rf "$root/$stage"; mkdir -p "$root/$stage"
  tar -xzf - -C "$root/$stage"
  test -d "$root/$stage"
' sh "$MEDIA_PATH" "$MEDIA_STAGE" < "$BUNDLE/media.tar.gz"

# Cut over while application writes are stopped. Both swaps retain their previous state until health passes.
echo "Stopping backend and swapping staged recovery point..."
compose stop "$BACKEND_SERVICE"
BACKEND_STOPPED=true
DB_SWAP_STARTED=true
sql_admin <<SQL
SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname IN ('$DB_NAME', '$STAGE_DB') AND pid <> pg_backend_pid();
ALTER DATABASE "$DB_NAME" RENAME TO "$OLD_DB";
ALTER DATABASE "$STAGE_DB" RENAME TO "$DB_NAME";
SQL
DB_SWAPPED=true

MEDIA_SWAP_STARTED=true
compose run --rm --no-deps -T --entrypoint sh "$BACKEND_SERVICE" -c '
  set -eu; root=$1; stage=$2; old=$3; failed=".restore-failed-'"$STAMP"'"
  rollback_media() {
    code=$?
    if [ "$code" -ne 0 ] && [ -d "$root/$old" ]; then
      rm -rf "$root/$failed"; mkdir -p "$root/$failed"
      find "$root" -mindepth 1 -maxdepth 1 ! -name "$stage" ! -name "$old" ! -name "$failed" -exec mv -t "$root/$failed" -- {} + || true
      find "$root/$old" -mindepth 1 -maxdepth 1 -exec mv -t "$root" -- {} + || true
      rmdir "$root/$old" 2>/dev/null || true
      rm -rf "$root/$failed"
    fi
    exit "$code"
  }
  trap rollback_media EXIT
  rm -rf "$root/$old"; mkdir -p "$root/$old"
  find "$root" -mindepth 1 -maxdepth 1 ! -name "$stage" ! -name "$old" -exec mv -t "$root/$old" -- {} +
  find "$root/$stage" -mindepth 1 -maxdepth 1 -exec mv -t "$root" -- {} +
  rmdir "$root/$stage"
  trap - EXIT
' sh "$MEDIA_PATH" "$MEDIA_STAGE" "$MEDIA_OLD"
MEDIA_SWAPPED=true

compose start "$BACKEND_SERVICE"
BACKEND_STOPPED=false
compose up -d --wait --wait-timeout 180 "$BACKEND_SERVICE"
compose exec -T "$BACKEND_SERVICE" curl -fsS http://localhost:8080/actuator/health/readiness >/dev/null

# Health passed: the new recovery point is committed. Cleanup of rollback copies is best-effort
# and must never trigger a partial rollback after either old half has already been deleted.
DB_SWAP_STARTED=false
DB_SWAPPED=false
MEDIA_SWAP_STARTED=false
MEDIA_SWAPPED=false
trap - ERR INT TERM
sql_admin <<SQL || echo "Warning: previous database $OLD_DB was retained for manual cleanup." >&2
SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '$OLD_DB' AND pid <> pg_backend_pid();
DROP DATABASE "$OLD_DB";
SQL
compose run --rm --no-deps -T --entrypoint sh "$BACKEND_SERVICE" -c 'rm -rf "$1/$2"' sh "$MEDIA_PATH" "$MEDIA_OLD" \
  || echo "Warning: previous media directory $MEDIA_OLD was retained for manual cleanup." >&2
cleanup_stage
printf 'Restore completed atomically from: %s\n' "$BUNDLE"
