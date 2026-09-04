#!/usr/bin/env bash
set -euo pipefail
if [[ $# -ne 1 ]]; then echo "Usage: $0 ./backups/snowops-YYYYMMDDTHHMMSSZ" >&2; exit 2; fi
BUNDLE=$1
COMPOSE_FILE=${COMPOSE_FILE:-docker-compose.prod.yml}
ENV_FILE=${ENV_FILE:-.env.prod}
COMPOSE_ARGS=()
if [[ -f "$ENV_FILE" ]]; then
  COMPOSE_ARGS+=(--env-file "$ENV_FILE")
fi
COMPOSE_ARGS+=(-f "$COMPOSE_FILE")
compose() { docker compose "${COMPOSE_ARGS[@]}" "$@"; }
DB_SERVICE=${DB_SERVICE:-db}
for required in database.dump media.tar.gz manifest.env SHA256SUMS; do
  [[ -f "$BUNDLE/$required" ]] || { echo "Missing backup member: $required" >&2; exit 1; }
done
(
  cd "$BUNDLE"
  sha256sum -c SHA256SUMS
  tar -tzf media.tar.gz > media-members.tmp
  if tar -tvzf media.tar.gz | awk 'substr($1,1,1) != "-" && substr($1,1,1) != "d" { exit 1 }'; then :; else
    echo "Media archive contains a non-regular entry (for example a symbolic or hard link)." >&2
    rm -f media-members.tmp
    exit 1
  fi
  while IFS= read -r member; do
    case "$member" in
      /*|../*|*/../*|*/..)
        echo "Unsafe path in media archive: $member" >&2
        rm -f media-members.tmp
        exit 1
        ;;
    esac
  done < media-members.tmp
  rm -f media-members.tmp
)
compose exec -T "$DB_SERVICE" pg_restore --list < "$BUNDLE/database.dump" >/dev/null
echo "Backup verified: $BUNDLE"
