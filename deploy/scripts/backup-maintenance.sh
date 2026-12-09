#!/usr/bin/env bash
set -euo pipefail
umask 077

: "${LICITAHUB_ENV_FILE:?Set LICITAHUB_ENV_FILE}"
: "${LICITAHUB_COMPOSE_FILE:?Set LICITAHUB_COMPOSE_FILE}"
: "${BACKUP_PASSPHRASE_FILE:?Set BACKUP_PASSPHRASE_FILE}"

compose=(docker compose --env-file "$LICITAHUB_ENV_FILE" -f "$LICITAHUB_COMPOSE_FILE")
restart_backend() { "${compose[@]}" start backend >/dev/null; }
"${compose[@]}" stop backend
trap restart_backend EXIT
export LICITAHUB_BACKEND_QUIESCED=1
"$(dirname "$0")/backup.sh"
