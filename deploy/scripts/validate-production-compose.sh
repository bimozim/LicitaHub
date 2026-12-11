#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
work=$(mktemp -d "${TMPDIR:-/tmp}/licitahub-compose.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
install -d -m 0700 "$work/secrets" "$work/acme/webroot" "$work/acme/config"
for name in database_password rabbitmq_password smtp_password jwt-private.pem jwt-public.pem auth_recovery_hmac_key auth_outbox_encryption_key tls-private-key.pem; do
  printf 'placeholder-only-not-a-secret\n' > "$work/secrets/$name"
  chmod 0440 "$work/secrets/$name"
done

PRODUCTION_SECRET_DIR="$work/secrets" \
ACME_DATA_DIR="$work/acme" \
ACME_CONFIG_DIR="$work/acme/config" \
  docker compose --env-file "$root/deploy/production.env.example" \
    -f "$root/compose.production.yml" config --quiet
PRODUCTION_SECRET_DIR="$work/secrets" \
ACME_DATA_DIR="$work/acme" \
ACME_CONFIG_DIR="$work/acme/config" \
  docker compose --env-file "$root/deploy/production.env.example" \
    -f "$root/compose.production.yml" \
    -f "$root/compose.private-homologation.yml" config --quiet
echo "Production and private homologation Compose syntax with synthetic substitutions is valid."
