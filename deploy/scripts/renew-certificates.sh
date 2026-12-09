#!/usr/bin/env bash
set -euo pipefail

: "${ACME_CONFIG_DIR:?Set ACME_CONFIG_DIR}"
: "${ACME_DATA_DIR:?Set ACME_DATA_DIR}"
: "${LICITAHUB_ENV_FILE:?Set LICITAHUB_ENV_FILE}"
: "${LICITAHUB_COMPOSE_FILE:?Set LICITAHUB_COMPOSE_FILE}"
: "${LICITAHUB_DOMAIN:?Set LICITAHUB_DOMAIN}"
: "${PRODUCTION_SECRET_DIR:?Set PRODUCTION_SECRET_DIR}"

certbot renew --config-dir "$ACME_CONFIG_DIR" --work-dir "$ACME_DATA_DIR/work" \
  --logs-dir "$ACME_DATA_DIR/logs" --quiet
key_source="$ACME_CONFIG_DIR/live/$LICITAHUB_DOMAIN/privkey.pem"
[[ -s "$key_source" ]] || { echo "Renewed TLS private key is unavailable" >&2; exit 2; }
install -o root -g root -m 0440 "$key_source" "$PRODUCTION_SECRET_DIR/tls-private-key.pem"
docker compose --env-file "$LICITAHUB_ENV_FILE" -f "$LICITAHUB_COMPOSE_FILE" \
  up -d --no-deps --force-recreate edge
