#!/usr/bin/env bash
set -euo pipefail
umask 077

: "${BACKUP_PASSPHRASE_FILE:?Set BACKUP_PASSPHRASE_FILE to a protected file outside the repository}"
: "${BACKUP_OUTPUT_DIR:?Set BACKUP_OUTPUT_DIR}"
: "${LICITAHUB_ENV_FILE:?Set LICITAHUB_ENV_FILE}"
: "${LICITAHUB_COMPOSE_FILE:?Set LICITAHUB_COMPOSE_FILE}"
: "${PRODUCTION_SECRET_DIR:?Set PRODUCTION_SECRET_DIR}"
: "${LICITAHUB_BACKEND_QUIESCED:?Stop the backend through backup-maintenance.sh first}"
[[ "$LICITAHUB_BACKEND_QUIESCED" == "1" ]] || { echo "Refusing backup while application writes may continue" >&2; exit 2; }
if [[ "${UPLOAD_TO_OCI:-false}" == "true" && "${UPLOAD_TO_AZURE:-false}" == "true" ]]; then
  echo "Choose at most one remote backup target" >&2
  exit 2
fi
[[ -r "$BACKUP_PASSPHRASE_FILE" && -s "$BACKUP_PASSPHRASE_FILE" ]] || { echo "Backup encryption key file is unavailable" >&2; exit 2; }
[[ -r "$LICITAHUB_ENV_FILE" && -r "$LICITAHUB_COMPOSE_FILE" ]] || { echo "Production Compose configuration is unavailable" >&2; exit 2; }

install -d -m 0700 "$BACKUP_OUTPUT_DIR"
stage=$(mktemp -d "$BACKUP_OUTPUT_DIR/.licitahub-stage.XXXXXX")
trap 'rm -rf -- "$stage"' EXIT
timestamp=$(date -u +%Y%m%dT%H%M%SZ)
bundle="$BACKUP_OUTPUT_DIR/licitahub-$timestamp.tar.gz"
bundle_stage="$stage/licitahub-$timestamp.tar.gz"
[[ ! -e "$bundle" && ! -e "$bundle.sha256" ]] || { echo "Refusing to overwrite an existing backup artifact" >&2; exit 2; }

docker compose --env-file "$LICITAHUB_ENV_FILE" -f "$LICITAHUB_COMPOSE_FILE" \
  exec -T database sh -c 'set -eu; export PGPASSWORD="$(cat /run/secrets/POSTGRES_PASSWORD)"; exec pg_dump --host=127.0.0.1 --username="$POSTGRES_USER" --dbname="$POSTGRES_DB" --format=custom --no-password' \
  | gpg --batch --yes --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
      --symmetric --cipher-algo AES256 --output "$stage/database.dump.gpg"

docker compose --env-file "$LICITAHUB_ENV_FILE" -f "$LICITAHUB_COMPOSE_FILE" \
  run --rm --no-deps --entrypoint tar backend -C /var/lib/licitahub -czf - private-documents \
  | gpg --batch --yes --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
      --symmetric --cipher-algo AES256 --output "$stage/documents.tar.gz.gpg"

tar -C "$PRODUCTION_SECRET_DIR" --exclude=backup_passphrase --exclude=ghcr_read_token \
  -czf - database_password rabbitmq_password smtp_password jwt-private.pem jwt-public.pem tls-private-key.pem \
  auth_recovery_hmac_key auth_outbox_encryption_key \
  | gpg --batch --yes --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
      --symmetric --cipher-algo AES256 --output "$stage/runtime-secrets.tar.gz.gpg"
gpg --batch --yes --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --symmetric --cipher-algo AES256 --output "$stage/production.env.gpg" "$LICITAHUB_ENV_FILE"
gpg --batch --yes --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --symmetric --cipher-algo AES256 --output "$stage/compose.production.yml.gpg" "$LICITAHUB_COMPOSE_FILE"

gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt --output /dev/null "$stage/database.dump.gpg"
gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt --output /dev/null "$stage/documents.tar.gz.gpg"
gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt --output /dev/null "$stage/runtime-secrets.tar.gz.gpg"
gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt --output /dev/null "$stage/production.env.gpg"
gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt --output /dev/null "$stage/compose.production.yml.gpg"
(cd "$stage" && sha256sum database.dump.gpg documents.tar.gz.gpg runtime-secrets.tar.gz.gpg production.env.gpg compose.production.yml.gpg > SHA256SUMS)
tar -C "$stage" -czf "$bundle_stage" database.dump.gpg documents.tar.gz.gpg runtime-secrets.tar.gz.gpg production.env.gpg compose.production.yml.gpg SHA256SUMS
chmod 0600 "$bundle_stage"
(cd "$stage" && sha256sum "licitahub-$timestamp.tar.gz" > "licitahub-$timestamp.tar.gz.sha256")
# Publish only the complete encrypted archive; an interrupted tar stays inside
# the private staging directory and cannot be mistaken for a finished backup.
mv -- "$bundle_stage" "$bundle"
mv -- "$stage/licitahub-$timestamp.tar.gz.sha256" "$bundle.sha256"

if [[ "${UPLOAD_TO_OCI:-false}" == "true" ]]; then
  : "${OCI_BACKUP_NAMESPACE:?Set OCI_BACKUP_NAMESPACE}"
  : "${OCI_BACKUP_BUCKET:?Set OCI_BACKUP_BUCKET}"
  oci --auth instance_principal os object put --namespace-name "$OCI_BACKUP_NAMESPACE" \
    --bucket-name "$OCI_BACKUP_BUCKET" --name "$(basename "$bundle")" --file "$bundle" --force >/dev/null
  oci --auth instance_principal os object put --namespace-name "$OCI_BACKUP_NAMESPACE" \
    --bucket-name "$OCI_BACKUP_BUCKET" --name "$(basename "$bundle.sha256")" --file "$bundle.sha256" --force >/dev/null
fi

if [[ "${UPLOAD_TO_AZURE:-false}" == "true" ]]; then
  : "${AZURE_BACKUP_STORAGE_ACCOUNT:?Set AZURE_BACKUP_STORAGE_ACCOUNT}"
  : "${AZURE_BACKUP_CONTAINER:?Set AZURE_BACKUP_CONTAINER}"
  command -v az >/dev/null 2>&1 || { echo "Azure CLI is required when Azure Blob upload is enabled" >&2; exit 2; }
  az login --identity --output none
  az storage blob upload --auth-mode login --account-name "$AZURE_BACKUP_STORAGE_ACCOUNT" \
    --container-name "$AZURE_BACKUP_CONTAINER" --name "$(basename "$bundle")" \
    --file "$bundle" --overwrite false --only-show-errors --output none
  az storage blob upload --auth-mode login --account-name "$AZURE_BACKUP_STORAGE_ACCOUNT" \
    --container-name "$AZURE_BACKUP_CONTAINER" --name "$(basename "$bundle.sha256")" \
    --file "$bundle.sha256" --overwrite false --only-show-errors --output none
fi

if [[ "${UPLOAD_TO_OCI:-false}" == "true" || "${UPLOAD_TO_AZURE:-false}" == "true" ]]; then
  retention=${BACKUP_LOCAL_RETENTION_DAYS:-14}
  [[ "$retention" =~ ^[0-9]+$ && "$retention" -ge 7 ]] || { echo "Invalid local backup retention; expected at least 7 days" >&2; exit 2; }
  find "$BACKUP_OUTPUT_DIR" -maxdepth 1 -type f -name 'licitahub-*.tar.gz' -mtime "+$retention" -print0 \
    | while IFS= read -r -d '' old_bundle; do
        rm -f -- "$old_bundle" "$old_bundle.sha256"
      done
fi

echo "Encrypted LicitaHub backup created: $(basename "$bundle")"
