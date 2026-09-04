#!/usr/bin/env bash
set -euo pipefail
ENV_FILE=${ENV_FILE:-.env.prod}
COMPOSE_FILE=${COMPOSE_FILE:-docker-compose.prod.yml}
[[ -f "$ENV_FILE" ]] || { echo "Missing $ENV_FILE" >&2; exit 1; }
set -a
# shellcheck disable=SC1090
. "$ENV_FILE"
set +a
DOMAIN=${SNOWOPS_DOMAIN:-}
EMAIL=${SNOWOPS_ACME_EMAIL:-}
[[ "$DOMAIN" =~ ^[A-Za-z0-9.-]+$ && "$DOMAIN" == *.* ]] || { echo "Invalid SNOWOPS_DOMAIN" >&2; exit 1; }
[[ "$EMAIL" == *@*.* ]] || { echo "Set SNOWOPS_ACME_EMAIL" >&2; exit 1; }
CERT_DIR="deploy/certbot/conf/live/$DOMAIN"
if [[ -s "$CERT_DIR/fullchain.pem" && -s "$CERT_DIR/privkey.pem" && ${FORCE_TLS_ISSUE:-false} != true ]]; then
  echo "Certificate already exists for $DOMAIN. Use scripts/tls-renew.sh."
  exit 0
fi
mkdir -p deploy/certbot/conf deploy/certbot/lib deploy/certbot/www
COMPOSE_ARGS=(--env-file "$ENV_FILE" -f "$COMPOSE_FILE")
docker compose "${COMPOSE_ARGS[@]}" stop nginx >/dev/null 2>&1 || true
ARGS=(certonly --standalone --non-interactive --agree-tos --email "$EMAIL" -d "$DOMAIN" --keep-until-expiring)
[[ ${SNOWOPS_ACME_STAGING:-false} == true ]] && ARGS+=(--staging)
docker run --rm --network host \
  -v "$PWD/deploy/certbot/conf:/etc/letsencrypt" \
  -v "$PWD/deploy/certbot/lib:/var/lib/letsencrypt" \
  "${CERTBOT_IMAGE:-certbot/certbot:v2.11.0}" "${ARGS[@]}"
test -s "$CERT_DIR/fullchain.pem"
test -s "$CERT_DIR/privkey.pem"
docker compose "${COMPOSE_ARGS[@]}" up -d nginx
docker compose "${COMPOSE_ARGS[@]}" exec -T nginx nginx -t
printf 'TLS certificate issued and nginx started for %s\n' "$DOMAIN"
