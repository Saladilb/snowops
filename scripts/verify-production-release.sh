#!/usr/bin/env sh
set -eu

ENV_FILE=${ENV_FILE:-.env.prod}
COMPOSE_FILE=${COMPOSE_FILE:-docker-compose.prod.yml}
MANIFEST_OUT=${MANIFEST_OUT:-deploy/release-manifest.json}
MODE=${1:-production}
SOURCE_ARCHIVE=${SOURCE_ARCHIVE:-}

case "$MODE" in
  production) EXTRA="" ;;
  --ci) EXTRA="--allow-mutable-images" ;;
  *) echo "usage: $0 [--ci]" >&2; exit 2 ;;
esac

set -- scripts/release_manifest.py \
  --env-file "$ENV_FILE" \
  --compose-file "$COMPOSE_FILE" \
  --output "$MANIFEST_OUT"
if [ -n "$SOURCE_ARCHIVE" ]; then
  set -- "$@" --source-archive "$SOURCE_ARCHIVE"
fi
# shellcheck disable=SC2086
python3 "$@" $EXTRA

if command -v docker >/dev/null 2>&1; then
  docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" config --quiet
  if docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" config | grep -Eq '^[[:space:]]+build:'; then
    echo "ERROR: rendered production Compose contains build" >&2
    exit 1
  fi
else
  echo "release preflight: Docker not installed; rendered Compose validation NOT RUN" >&2
fi
