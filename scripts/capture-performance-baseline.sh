#!/usr/bin/env bash
set -euo pipefail
COMPOSE_FILE=${COMPOSE_FILE:-docker-compose.prod.yml}
ENV_FILE=${ENV_FILE:-.env.prod}
DB_SERVICE=${DB_SERVICE:-db}
OUTPUT=${OUTPUT:-performance-baseline.txt}
args=()
[[ -f "$ENV_FILE" ]] && args+=(--env-file "$ENV_FILE")
args+=(-f "$COMPOSE_FILE")
docker compose "${args[@]}" exec -T "$DB_SERVICE" sh -c \
  'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < scripts/performance-baseline.sql > "$OUTPUT"
test -s "$OUTPUT"
echo "Performance baseline captured: $OUTPUT"
