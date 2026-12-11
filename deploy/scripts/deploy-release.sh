#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

fail() { echo "$*" >&2; exit 2; }
require_command() { command -v "$1" >/dev/null 2>&1 || fail "Required deployment tool is unavailable: $1"; }
private_file() {
  local path=$1 mode owner group allow_root_group=${2:-false}
  [[ -f "$path" && ! -L "$path" && -r "$path" && -s "$path" ]] || fail "A required protected file is unavailable"
  mode=$(stat -c '%a' -- "$path") || fail "Could not validate protected file permissions"
  owner=$(stat -c '%u' -- "$path") || fail "Could not validate protected file ownership"
  group=$(stat -c '%g' -- "$path") || fail "Could not validate protected file group"
  [[ "$owner" == "$EUID" ]] || fail "A protected file is not owned by the deployment user"
  (( (8#$mode & 007) == 0 )) || fail "A protected file is accessible to other users"
  if (( (8#$mode & 070) != 0 )); then
    [[ "$allow_root_group" == true && "$mode" == 440 && "$owner" == 0 && "$group" == 0 && "$EUID" == 0 ]] || \
      fail "A protected file has unsafe group permissions"
  fi
}
config_value() {
  local key=$1 value
  value=$(awk -v key="$key" '
    /^[[:space:]]*#/ || /^[[:space:]]*$/ { next }
    index($0, "=") > 0 {
      name=substr($0, 1, index($0, "=")-1)
      if (name == key) { count++; result=substr($0, index($0, "=")+1) }
    }
    END { if (count != 1) exit 42; print result }
  ' "$LICITAHUB_ENV_FILE") || fail "Required configuration is missing or duplicated: $key"
  [[ -n "$value" ]] || fail "Required configuration is empty: $key"
  printf -v "$2" '%s' "$value"
}
valid_digest() { [[ "$1" =~ ^sha256:[a-f0-9]{64}$ ]]; }
valid_domain() {
  python3 - "$1" <<'PY'
import re,sys
domain=sys.argv[1]
labels=domain.rstrip('.').split('.')
valid=bool(domain) and len(domain) <= 253 and all(
    1 <= len(label) <= 63 and re.fullmatch(r'[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?', label)
    for label in labels)
raise SystemExit(0 if valid else 1)
PY
}
service_id() {
  local service=$1 id
  id=$("${compose[@]}" ps -q "$service") || return 1
  [[ -n "$id" && "$id" != *$'\n'* ]] || return 1
  printf '%s' "$id"
}
service_health() {
  local service=$1 id status attempts=90
  [[ "$service" != clamav ]] || attempts=900
  id=$(service_id "$service") || return 1
  for ((attempt = 1; attempt <= attempts; attempt++)); do
    status=$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}missing{{end}}' "$id") || return 1
    [[ "$status" == healthy ]] && return 0
    [[ "$status" != unhealthy && "$status" != missing ]] || return 1
    sleep 2
  done
  return 1
}
rollback_release() {
  local rollback_ok=1
  echo "Release check failed; restoring the previously recorded application and scanner image digests." >&2
  export LICITAHUB_BACKEND_IMAGE=$previous_backend_image
  export LICITAHUB_FRONTEND_IMAGE=$previous_frontend_image
  export LICITAHUB_CLAMAV_IMAGE=$previous_clamav_image
  "${compose[@]}" up -d --no-deps clamav || rollback_ok=0
  service_health clamav || rollback_ok=0
  "${compose[@]}" up -d --no-deps backend || rollback_ok=0
  service_health backend || rollback_ok=0
  "${compose[@]}" up -d --no-deps edge || rollback_ok=0
  service_health edge || rollback_ok=0
  curl --fail --silent --show-error --max-time 15 "https://${domain}/" >/dev/null || rollback_ok=0
  if (( rollback_ok )); then
    echo "Previous application images are healthy again. Database migrations were not rolled back." >&2
  else
    echo "Automatic image rollback did not pass every health check; operator intervention is required." >&2
  fi
  return $(( rollback_ok == 1 ? 0 : 1 ))
}
cleanup() {
  local exit_code=$?
  trap - EXIT
  if (( rollback_required && ! release_succeeded )); then
    rollback_release || exit_code=1
  fi
  if [[ -n "${docker_config_dir:-}" && -d "$docker_config_dir" ]]; then
    rm -rf -- "$docker_config_dir"
  fi
  exit "$exit_code"
}

rollback_required=0
release_succeeded=0
docker_config_dir=''

backend_digest=${1:?Expected backend image digest sha256:...}
frontend_digest=${2:?Expected frontend image digest sha256:...}
clamav_digest=${3:?Expected ClamAV image digest sha256:...}
if ! valid_digest "$backend_digest" || ! valid_digest "$frontend_digest" || ! valid_digest "$clamav_digest"; then
  fail "Backend, frontend, and scanner images must be selected by immutable sha256 digest"
fi

LICITAHUB_ENV_FILE=${LICITAHUB_ENV_FILE:-/etc/licitahub/production.env}
LICITAHUB_COMPOSE_FILE=${LICITAHUB_COMPOSE_FILE:-/opt/licitahub/compose.production.yml}
[[ -f "$LICITAHUB_ENV_FILE" && ! -L "$LICITAHUB_ENV_FILE" && -r "$LICITAHUB_ENV_FILE" ]] || \
  fail "Protected production configuration is unavailable"
[[ -f "$LICITAHUB_COMPOSE_FILE" && ! -L "$LICITAHUB_COMPOSE_FILE" && -r "$LICITAHUB_COMPOSE_FILE" ]] || \
  fail "Production Compose configuration is unavailable"
private_file "$LICITAHUB_ENV_FILE"

config_value GHCR_OWNER GHCR_OWNER
config_value GHCR_USERNAME GHCR_USERNAME
config_value GHCR_READ_TOKEN_FILE GHCR_READ_TOKEN_FILE
config_value PRODUCTION_SECRET_DIR PRODUCTION_SECRET_DIR
config_value BACKUP_OUTPUT_DIR BACKUP_OUTPUT_DIR
config_value BACKUP_PASSPHRASE_FILE BACKUP_PASSPHRASE_FILE
config_value UPLOAD_TO_OCI UPLOAD_TO_OCI
config_value UPLOAD_TO_AZURE UPLOAD_TO_AZURE
config_value OCI_BACKUP_NAMESPACE OCI_BACKUP_NAMESPACE
config_value OCI_BACKUP_BUCKET OCI_BACKUP_BUCKET
config_value AZURE_BACKUP_STORAGE_ACCOUNT AZURE_BACKUP_STORAGE_ACCOUNT
config_value AZURE_BACKUP_CONTAINER AZURE_BACKUP_CONTAINER
config_value BACKUP_LOCAL_RETENTION_DAYS BACKUP_LOCAL_RETENTION_DAYS
domain=''
config_value LICITAHUB_DOMAIN domain
config_value MIGRATION_BACKWARD_COMPATIBLE MIGRATION_BACKWARD_COMPATIBLE
export LICITAHUB_ENV_FILE LICITAHUB_COMPOSE_FILE GHCR_OWNER GHCR_USERNAME GHCR_READ_TOKEN_FILE \
  PRODUCTION_SECRET_DIR BACKUP_OUTPUT_DIR BACKUP_PASSPHRASE_FILE UPLOAD_TO_OCI UPLOAD_TO_AZURE \
  OCI_BACKUP_NAMESPACE OCI_BACKUP_BUCKET AZURE_BACKUP_STORAGE_ACCOUNT AZURE_BACKUP_CONTAINER \
  BACKUP_LOCAL_RETENTION_DAYS
[[ "$GHCR_OWNER" =~ ^[a-z0-9][a-z0-9-]{0,38}$ ]] || fail "GHCR_OWNER has an invalid format"
[[ "$GHCR_USERNAME" =~ ^[A-Za-z_][A-Za-z0-9_-]*$ ]] || fail "GHCR_USERNAME has an invalid format"
[[ "$UPLOAD_TO_OCI" == true || "$UPLOAD_TO_OCI" == false ]] || fail "UPLOAD_TO_OCI must be true or false"
[[ "$UPLOAD_TO_AZURE" == true || "$UPLOAD_TO_AZURE" == false ]] || fail "UPLOAD_TO_AZURE must be true or false"
[[ "$UPLOAD_TO_OCI" != true || "$UPLOAD_TO_AZURE" != true ]] || fail "Select only one off-host backup destination"
if [[ "$UPLOAD_TO_OCI" == true ]]; then
  [[ "$OCI_BACKUP_NAMESPACE" =~ ^[A-Za-z0-9_-]+$ && "$OCI_BACKUP_BUCKET" =~ ^[A-Za-z0-9._-]+$ ]] || \
    fail "OCI backup destination has an invalid format"
elif [[ "$UPLOAD_TO_AZURE" == true ]]; then
  [[ "$AZURE_BACKUP_STORAGE_ACCOUNT" =~ ^[a-z0-9]{3,24}$ && \
     "$AZURE_BACKUP_CONTAINER" =~ ^[a-z0-9]([a-z0-9-]{1,61}[a-z0-9])$ ]] || \
    fail "Azure Blob backup destination has an invalid format"
else
  fail "Refusing release without required off-host backup upload"
fi
[[ "$MIGRATION_BACKWARD_COMPATIBLE" == I_CONFIRMED_BACKWARD_COMPATIBLE ]] || \
  fail "Explicit confirmation of backward-compatible database migrations is required"
if [[ ! "$BACKUP_LOCAL_RETENTION_DAYS" =~ ^[0-9]+$ ]] || (( BACKUP_LOCAL_RETENTION_DAYS < 7 )); then
  fail "Backup retention must be an integer of at least seven days"
fi
valid_domain "$domain" || fail "LICITAHUB_DOMAIN is not a valid DNS name"

private_file "$GHCR_READ_TOKEN_FILE"
private_file "$BACKUP_PASSPHRASE_FILE"
[[ -d "$PRODUCTION_SECRET_DIR" && ! -L "$PRODUCTION_SECRET_DIR" ]] || fail "Production secret directory is unavailable"
secret_dir_mode=$(stat -c '%a' -- "$PRODUCTION_SECRET_DIR") || fail "Could not validate production secret directory permissions"
secret_dir_owner=$(stat -c '%u' -- "$PRODUCTION_SECRET_DIR") || fail "Could not validate production secret directory ownership"
if [[ "$secret_dir_owner" != "$EUID" ]] || (( (8#$secret_dir_mode & 077) != 0 )); then
  fail "Production secret directory must be owned by the deployment user and private"
fi
for secret_name in database_password rabbitmq_password smtp_password jwt-private.pem jwt-public.pem \
    tls-private-key.pem auth_recovery_hmac_key auth_outbox_encryption_key; do
  private_file "$PRODUCTION_SECRET_DIR/$secret_name" true
done
if [[ -d "$BACKUP_OUTPUT_DIR" ]]; then
  [[ -w "$BACKUP_OUTPUT_DIR" ]] || fail "Backup destination is not writable"
else
  [[ -d "$(dirname "$BACKUP_OUTPUT_DIR")" && -w "$(dirname "$BACKUP_OUTPUT_DIR")" ]] || \
    fail "Backup destination parent is unavailable or not writable"
fi

for tool in docker curl python3 stat awk realpath mktemp; do require_command "$tool"; done
docker info >/dev/null 2>&1 || fail "Docker daemon is inaccessible"
compose=(docker compose --env-file "$LICITAHUB_ENV_FILE" -f "$LICITAHUB_COMPOSE_FILE")
docker compose version >/dev/null 2>&1 || fail "Docker Compose is unavailable"

owner=${GHCR_OWNER,,}
export LICITAHUB_BACKEND_IMAGE="ghcr.io/${owner}/licitahub-backend@${backend_digest}"
export LICITAHUB_FRONTEND_IMAGE="ghcr.io/${owner}/licitahub-frontend@${frontend_digest}"
export LICITAHUB_CLAMAV_IMAGE="ghcr.io/${owner}/licitahub-clamav@${clamav_digest}"
"${compose[@]}" config --quiet || fail "Production Compose configuration is invalid for the requested release"
previous_backend_id=$(service_id backend) || fail "Could not identify the currently deployed backend"
previous_edge_id=$(service_id edge) || fail "Could not identify the currently deployed proxy"
previous_clamav_id=$(service_id clamav) || fail "Could not identify the currently deployed scanner"
previous_backend_image=$(docker inspect --format '{{.Config.Image}}' "$previous_backend_id") || fail "Could not record the current backend image"
previous_frontend_image=$(docker inspect --format '{{.Config.Image}}' "$previous_edge_id") || fail "Could not record the current proxy image"
previous_clamav_image=$(docker inspect --format '{{.Config.Image}}' "$previous_clamav_id") || fail "Could not record the current scanner image"
[[ "$previous_backend_image" =~ ^ghcr\.io/${owner}/licitahub-backend@sha256:[a-f0-9]{64}$ ]] || \
  fail "Current backend image is not pinned to a recoverable digest"
[[ "$previous_frontend_image" =~ ^ghcr\.io/${owner}/licitahub-frontend@sha256:[a-f0-9]{64}$ ]] || \
  fail "Current proxy image is not pinned to a recoverable digest"
[[ "$previous_clamav_image" =~ ^ghcr\.io/${owner}/licitahub-clamav@sha256:[a-f0-9]{64}$ || \
   "$previous_clamav_image" =~ ^clamav/clamav-debian:1\.5\.5@sha256:[a-f0-9]{64}$ ]] || \
  fail "Current scanner image is not pinned to an approved recoverable digest"
echo "Recorded rollback backend digest: ${previous_backend_image##*@}"
echo "Recorded rollback proxy digest: ${previous_frontend_image##*@}"
echo "Recorded rollback scanner digest: ${previous_clamav_image##*@}"
docker image inspect "$previous_backend_image" >/dev/null || fail "Previous backend image is unavailable for rollback"
docker image inspect "$previous_frontend_image" >/dev/null || fail "Previous proxy image is unavailable for rollback"
docker image inspect "$previous_clamav_image" >/dev/null || fail "Previous scanner image is unavailable for rollback"
service_health backend || fail "Currently deployed backend is not healthy"
service_health edge || fail "Currently deployed proxy is not healthy"
service_health clamav || fail "Currently deployed scanner is not healthy"
curl --fail --silent --show-error --max-time 15 "https://${domain}/" >/dev/null || \
  fail "Current HTTPS endpoint is not healthy; refusing to start a release"

export LICITAHUB_BACKEND_IMAGE=$previous_backend_image LICITAHUB_FRONTEND_IMAGE=$previous_frontend_image
export LICITAHUB_CLAMAV_IMAGE=$previous_clamav_image
"${compose[@]}" config --quiet || fail "The recorded rollback configuration is invalid"
export LICITAHUB_BACKEND_IMAGE="ghcr.io/${owner}/licitahub-backend@${backend_digest}"
export LICITAHUB_FRONTEND_IMAGE="ghcr.io/${owner}/licitahub-frontend@${frontend_digest}"
export LICITAHUB_CLAMAV_IMAGE="ghcr.io/${owner}/licitahub-clamav@${clamav_digest}"

# Pull and verify images before stopping services. Keep registry credentials in a private, ephemeral directory.
docker_config_dir=$(mktemp -d "${TMPDIR:-/run}/licitahub-docker-config.XXXXXX") || fail "Could not create private Docker credential storage"
chmod 0700 "$docker_config_dir"
export DOCKER_CONFIG=$docker_config_dir
trap cleanup EXIT
docker login ghcr.io --username "$GHCR_USERNAME" --password-stdin < "$GHCR_READ_TOKEN_FILE" >/dev/null || \
  fail "Container registry authentication failed"
"${compose[@]}" pull backend edge clamav || fail "Could not pull the requested release images"
docker image inspect "$LICITAHUB_BACKEND_IMAGE" >/dev/null || fail "Pulled backend digest is unavailable"
docker image inspect "$LICITAHUB_FRONTEND_IMAGE" >/dev/null || fail "Pulled proxy digest is unavailable"
docker image inspect "$LICITAHUB_CLAMAV_IMAGE" >/dev/null || fail "Pulled scanner digest is unavailable"

# Backup tooling briefly stops the old backend and restarts it via its own EXIT trap.
"$(dirname "$0")/backup-maintenance.sh" || fail "Required pre-release backup failed; no release images were activated"
service_health backend || fail "Backend did not return healthy after the backup"

rollback_required=1
release_succeeded=0
"${compose[@]}" up -d --no-deps clamav || fail "Could not activate the requested ClamAV image"
service_health clamav || fail "Updated ClamAV health check failed"
"${compose[@]}" up -d --no-deps backend || fail "Could not activate the requested backend image"
service_health backend || fail "Updated backend health check failed"
"${compose[@]}" up -d --no-deps edge || fail "Could not activate the requested proxy image"
service_health edge || fail "Updated proxy health check failed"
curl --fail --silent --show-error --max-time 15 "https://${domain}/" >/dev/null || \
  fail "Post-release HTTPS health check failed"
rollback_required=0
release_succeeded=1
echo "Release health checks passed for backend, proxy, and scanner image digests. Database migration rollback is intentionally manual."
