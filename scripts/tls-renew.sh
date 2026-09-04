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
[[ "$DOMAIN" =~ ^[A-Za-z0-9.-]+$ ]] || { echo "Invalid SNOWOPS_DOMAIN" >&2; exit 1; }
COMPOSE_ARGS=(--env-file "$ENV_FILE" -f "$COMPOSE_FILE")
docker compose "${COMPOSE_ARGS[@]}" run --rm --no-deps certbot renew --webroot -w /var/www/certbot --quiet
docker compose "${COMPOSE_ARGS[@]}" exec -T nginx nginx -t
docker compose "${COMPOSE_ARGS[@]}" exec -T nginx nginx -s reload
CERT="deploy/certbot/conf/live/$DOMAIN/fullchain.pem"
test -s "$CERT"
openssl x509 -in "$CERT" -noout -checkend "${SNOWOPS_TLS_ALERT_SECONDS:-1209600}" || {
  echo "TLS certificate for $DOMAIN expires within alert window." >&2
  exit 1
}
openssl x509 -in "$CERT" -noout -enddate
