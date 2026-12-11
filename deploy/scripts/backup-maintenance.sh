#!/usr/bin/env bash
set -euo pipefail
umask 077

: "${LICITAHUB_ENV_FILE:?Set LICITAHUB_ENV_FILE}"
: "${LICITAHUB_COMPOSE_FILE:?Set LICITAHUB_COMPOSE_FILE}"
: "${BACKUP_PASSPHRASE_FILE:?Set BACKUP_PASSPHRASE_FILE}"
if [[ "${LICITAHUB_BACKUP_REQUIRE_SYSTEMD:-false}" == "true" ]]; then
  invocation_id=${INVOCATION_ID:-}
  unit_invocation_id=$(systemctl show --property=InvocationID --value licitahub-backup.service 2>/dev/null || true)
  if [[ -z "$invocation_id" || -z "$unit_invocation_id" || "$invocation_id" != "$unit_invocation_id" ]] ||
    ! systemctl is-active --quiet licitahub-backup.service; then
    echo "Azure backup must run through its active tracked systemd unit" >&2
    exit 2
  fi
fi

compose=(docker compose --env-file "$LICITAHUB_ENV_FILE" -f "$LICITAHUB_COMPOSE_FILE")
restart_backend() {
  if [[ -n "${LICITAHUB_BACKUP_RESTART_GUARD:-}" ]]; then
    if ! "$LICITAHUB_BACKUP_RESTART_GUARD" check-start-window; then
      echo "Skipping backend restart because the approved service window or synchronized clock is unavailable" >&2
      return 0
    fi
  fi
  "${compose[@]}" start backend >/dev/null
}
"${compose[@]}" stop backend
trap restart_backend EXIT
export LICITAHUB_BACKEND_QUIESCED=1
"$(dirname "$0")/backup.sh"
