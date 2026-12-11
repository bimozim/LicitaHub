#!/usr/bin/env bash
set -euo pipefail
umask 077

repo_root=$(cd "$(dirname "$0")/../../.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
fakebin="$tmp/bin"
mkdir -p "$fakebin" "$tmp/docker-root" "$tmp/tmp"
export FAKE_DOCKER_ROOT="$tmp/docker-root" FORBIDDEN_LOG="$tmp/forbidden.log" FAKE_DOCKER_TRACE="$tmp/docker.trace"

fail() { echo "FAIL: $*" >&2; exit 1; }
pass() { echo "PASS: $*"; }

cat > "$fakebin/docker" <<'SH'
#!/usr/bin/env bash
set -euo pipefail
if [[ ${1:-} == info ]]; then
  [[ ${DOCKER_SCENARIO:-} != daemon-down ]] || exit 18
  [[ ${2:-} == --format ]] && { printf '%s\n' "$FAKE_DOCKER_ROOT"; exit 0; }
  exit 0
fi
if [[ ${1:-} == ps ]]; then
  [[ ${DOCKER_SCENARIO:-} != ps-error ]] || exit 19
  [[ ${DOCKER_SCENARIO:-} != containers ]] || printf 'container-id\n'
  exit 0
fi
if [[ ${1:-} == image && ${2:-} == ls ]]; then
  [[ ${DOCKER_SCENARIO:-} != image-error ]] || exit 20
  [[ ${DOCKER_SCENARIO:-} != images ]] || printf 'image-id\n'
  exit 0
fi
if [[ ${1:-} == volume && ${2:-} == ls ]]; then
  [[ ${DOCKER_SCENARIO:-} != volume-error ]] || exit 21
  [[ ${DOCKER_SCENARIO:-} != volumes ]] || printf 'volume-id\n'
  exit 0
fi
if [[ ${1:-} == network && ${2:-} == ls ]]; then
  [[ ${DOCKER_SCENARIO:-} != network-error ]] || exit 24
  [[ ${DOCKER_SCENARIO:-} != networks ]] || printf 'custom-network-id\n'
  exit 0
fi
if [[ ${1:-} == builder && ${2:-} == du ]]; then
  [[ ${DOCKER_SCENARIO:-} != builder-error ]] || exit 22
  [[ ${DOCKER_SCENARIO:-} != build-cache ]] || printf 'cache-id\n'
  exit 0
fi
if [[ ${1:-} == inspect || ${1:-} == compose || ${1:-} == login ]]; then exit 0; fi
exit 23
SH
for command in systemctl mkfs.ext4 mount install; do
  cat > "$fakebin/$command" <<'SH'
#!/usr/bin/env bash
printf '%s\n' "${0##*/} $*" >> "$FORBIDDEN_LOG"
exit 99
SH
  chmod 0700 "$fakebin/$command"
done
chmod 0700 "$fakebin/docker"
export PATH="$fakebin:$PATH"

prepare="$repo_root/deploy/scripts/prepare-data-volume.sh"
# The path is derived from repo_root so the test also runs from a copied checkout.
# shellcheck disable=SC1090
source "$prepare"
valid_device='{"blockdevices":[{"name":"/dev/mockdisk","type":"disk","fstype":null,"mountpoints":[null],"maj:min":"8:0"}]}'
[[ "$(check_device_tree "$valid_device" '8:1' '8:1' /dev/mockdisk)" == 8:0 ]] || fail "blank independent disk fixture was rejected"
pass "device verifier accepts only the synthetic blank independent disk fixture"
DATA_VOLUME_CONFIRMATION=I_CONFIRM_FORMAT:/dev/mockdisk confirm_blank_device /dev/mockdisk || fail "exact disk confirmation was rejected"
DATA_VOLUME_CONFIRMATION=I_CONFIRM_FORMAT:/dev/other confirm_blank_device /dev/mockdisk && fail "confirmation for another disk was accepted"
pass "format confirmation is bound to the exact canonical device path"
mock_sysfs="$tmp/sysfs"
mkdir -p "$mock_sysfs/mockdisk/holders" "$mock_sysfs/mockdisk/slaves"
check_block_dependencies mockdisk "$mock_sysfs" || fail "empty synthetic holder/slave lists were rejected"
touch "$mock_sysfs/mockdisk/holders/mapper"
check_block_dependencies mockdisk "$mock_sysfs" && fail "active synthetic holder dependency was accepted"
rm -f "$mock_sysfs/mockdisk/holders/mapper"
touch "$mock_sysfs/mockdisk/slaves/physical"
check_block_dependencies mockdisk "$mock_sysfs" && fail "synthetic active slave dependency was accepted"
rm -rf "$mock_sysfs/mockdisk/slaves"
check_block_dependencies mockdisk "$mock_sysfs" && fail "missing sysfs dependency information was accepted"
pass "holder/slave checks reject active or inconclusive sysfs state"
expect_device_rejection() {
  local name=$1 json=$2 root=${3:-8:1} docker=${4:-8:1}
  if check_device_tree "$json" "$root" "$docker" /dev/mockdisk >/dev/null 2>&1; then fail "device verifier accepted $name"; fi
  pass "device verifier rejects synthetic $name"
}
expect_device_rejection mounted '{"blockdevices":[{"name":"/dev/mockdisk","type":"disk","fstype":null,"mountpoints":["/mnt"],"maj:min":"8:0"}]}'
expect_device_rejection partitioned '{"blockdevices":[{"name":"/dev/mockdisk","type":"disk","fstype":null,"mountpoints":[null],"maj:min":"8:0","children":[{"name":"/dev/mockdisk1","type":"part"}]}]}'
expect_device_rejection LVM-signature '{"blockdevices":[{"name":"/dev/mockdisk","type":"disk","fstype":"LVM2_member","mountpoints":[null],"maj:min":"8:0"}]}'
expect_device_rejection RAID-signature '{"blockdevices":[{"name":"/dev/mockdisk","type":"disk","fstype":"linux_raid_member","mountpoints":[null],"maj:min":"8:0"}]}'
expect_device_rejection operating-system-device "$valid_device" 8:0
expect_device_rejection Docker-data-device "$valid_device" 8:0 8:0
expect_device_rejection managed-logical-device '{"blockdevices":[{"name":"/dev/mockdisk","type":"lvm","fstype":null,"mountpoints":[null],"maj:min":"8:0"}]}'

expect_prepare_failure() {
  local scenario=$1 expected=$2 output
  : > "$FORBIDDEN_LOG"
  if output=$(env DOCKER_SCENARIO="$scenario" DATA_DEVICE=/dev/null \
      DATA_VOLUME_CONFIRMATION=I_CONFIRM_FORMAT:/dev/null bash "$prepare" 2>&1); then
    fail "prepare-data-volume accepted $scenario"
  fi
  [[ "$output" == *"$expected"* ]] || fail "prepare-data-volume did not fail closed for $scenario"
  [[ ! -s "$FORBIDDEN_LOG" ]] || fail "prepare-data-volume invoked a destructive command for $scenario"
  pass "prepare-data-volume fails closed for $scenario"
}
expect_prepare_failure daemon-down "Docker daemon is inaccessible"
expect_prepare_failure ps-error "Could not verify Docker containers"
expect_prepare_failure image-error "Could not verify Docker images"
expect_prepare_failure volume-error "Could not verify Docker volumes"
expect_prepare_failure network-error "Could not verify custom Docker networks"
expect_prepare_failure builder-error "Could not verify Docker build cache"
expect_prepare_failure containers "Docker contains"
expect_prepare_failure images "Docker contains"
expect_prepare_failure volumes "Docker contains"
expect_prepare_failure networks "Docker contains"
expect_prepare_failure build-cache "Docker contains"
expect_prepare_failure '' "DATA_DEVICE is not an accessible block device"

release_dir="$tmp/release/deploy/scripts"
mkdir -p "$release_dir" "$tmp/secrets" "$tmp/backups" "$tmp/app"
cp "$repo_root/deploy/scripts/deploy-release.sh" "$release_dir/deploy-release.sh"
cat > "$release_dir/backup-maintenance.sh" <<'SH'
#!/usr/bin/env bash
set -euo pipefail
[[ -n ${LICITAHUB_ENV_FILE:-} && -n ${LICITAHUB_COMPOSE_FILE:-} && -n ${BACKUP_PASSPHRASE_FILE:-} ]]
[[ -n ${BACKUP_OUTPUT_DIR:-} ]]
[[ ( ${UPLOAD_TO_OCI:-false} == true && ${UPLOAD_TO_AZURE:-false} == false ) || \
   ( ${UPLOAD_TO_OCI:-false} == false && ${UPLOAD_TO_AZURE:-false} == true ) ]]
[[ ${SIMULATE_BACKUP_FAILURE:-0} == 0 ]]
SH
chmod 0700 "$release_dir/backup-maintenance.sh"
printf 'synthetic-token\n' > "$tmp/token"
printf 'synthetic-passphrase\n' > "$tmp/passphrase"
chmod 0600 "$tmp/token" "$tmp/passphrase"
for name in database_password rabbitmq_password smtp_password jwt-private.pem jwt-public.pem tls-private-key.pem auth_recovery_hmac_key auth_outbox_encryption_key; do
  printf 'synthetic-only\n' > "$tmp/secrets/$name"
  chmod 0600 "$tmp/secrets/$name"
done
cat > "$tmp/production.env" <<EOF
GHCR_OWNER=licita-hub
GHCR_USERNAME=deploy-user
GHCR_READ_TOKEN_FILE=$tmp/token
PRODUCTION_SECRET_DIR=$tmp/secrets
BACKUP_OUTPUT_DIR=$tmp/backups
BACKUP_PASSPHRASE_FILE=$tmp/passphrase
UPLOAD_TO_OCI=true
OCI_BACKUP_NAMESPACE=synthetic
OCI_BACKUP_BUCKET=synthetic-backups
UPLOAD_TO_AZURE=false
AZURE_BACKUP_STORAGE_ACCOUNT=syntheticbackup
AZURE_BACKUP_CONTAINER=synthetic-backups
BACKUP_LOCAL_RETENTION_DAYS=14
LICITAHUB_DOMAIN=licitahub.example.test
MIGRATION_BACKWARD_COMPATIBLE=I_CONFIRMED_BACKWARD_COMPATIBLE
EOF
chmod 0600 "$tmp/production.env"
printf 'services: {}\n' > "$tmp/compose.yml"

cat > "$fakebin/docker" <<'SH'
#!/usr/bin/env bash
set -euo pipefail
scenario=${SIMULATE_RELEASE:-success}
state=${SIMULATED_RELEASE_STATE:?}
old_backend='ghcr.io/licita-hub/licitahub-backend@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'
old_frontend='ghcr.io/licita-hub/licitahub-frontend@sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb'
old_clamav='clamav/clamav-debian:1.5.5@sha256:eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee'
read_state() { [[ -f "$state/$1" ]] && cat "$state/$1" || printf '%s' "$2"; }
printf '%s\n' "$*" >> "${FAKE_DOCKER_TRACE:-/dev/null}"
if [[ ${1:-} == info || ${1:-} == login ]]; then exit 0; fi
if [[ ${1:-} == image ]]; then exit 0; fi
if [[ ${1:-} == inspect ]]; then
  format=${3:-}; id=${4:-}
  case "$format" in
    *Config.Image*)
      case "$id" in
        backend-id) read_state backend "$old_backend" ;;
        edge-id) read_state edge "$old_frontend" ;;
        clamav-id) read_state clamav "$old_clamav" ;;
        *) exit 35 ;;
      esac
      ;;
    *State.Health*)
      case "$id" in
        backend-id) image=$(read_state backend "$old_backend") ;;
        edge-id) image=$(read_state edge "$old_frontend") ;;
        clamav-id) image=$(read_state clamav "$old_clamav") ;;
        *) exit 35 ;;
      esac
      if [[ $scenario == rollback-fails && -f "$state/release-started" && $id == backend-id && $image == *aaaaaaaa* ]]; then echo unhealthy
      elif [[ $scenario == backend-health-fails && $id == backend-id && $image == *cccccccc* ]]; then echo unhealthy
      elif [[ $scenario == edge-health-fails && $id == edge-id && $image == *dddddddd* ]]; then echo unhealthy
      elif [[ $scenario == clamav-health-fails && $id == clamav-id && $image == *ffffffff* ]]; then echo unhealthy
      else echo healthy; fi
      ;;
  esac
  exit 0
fi
if [[ ${1:-} == compose ]]; then
  shift
  while [[ ${1:-} == --env-file || ${1:-} == -f ]]; do shift 2; done
  command=${1:-}; shift || true
  printf 'parsed-command=%s args=%s\n' "$command" "$*" >> "$FAKE_DOCKER_TRACE"
  case "$command" in
    version|config|pull) exit 0 ;;
    ps)
      service=${!#}
      case "$service" in
        backend) printf 'backend-id\n' ;;
        edge) printf 'edge-id\n' ;;
        clamav) printf 'clamav-id\n' ;;
        *) exit 36 ;;
      esac
      ;;
    up)
      service=${@: -1}
      if [[ $service == backend ]]; then
        if [[ $scenario == backend-up-fails && ${LICITAHUB_BACKEND_IMAGE:-} == *cccccccc* ]]; then exit 31; fi
        printf '%s' "${LICITAHUB_BACKEND_IMAGE:-$old_backend}" > "$state/backend"
        [[ ${LICITAHUB_BACKEND_IMAGE:-} != *cccccccc* ]] || : > "$state/release-started"
      elif [[ $service == edge ]]; then
        if [[ ( $scenario == edge-up-fails || $scenario == rollback-fails ) && ${LICITAHUB_FRONTEND_IMAGE:-} == *dddddddd* ]]; then exit 32; fi
        printf '%s' "${LICITAHUB_FRONTEND_IMAGE:-$old_frontend}" > "$state/edge"
      elif [[ $service == clamav ]]; then
        if [[ $scenario == clamav-up-fails && ${LICITAHUB_CLAMAV_IMAGE:-} == *ffffffff* ]]; then exit 37; fi
        printf '%s' "${LICITAHUB_CLAMAV_IMAGE:-$old_clamav}" > "$state/clamav"
      fi
      exit 0
      ;;
    *) exit 33 ;;
  esac
  exit 0
fi
exit 34
SH
cat > "$fakebin/curl" <<'SH'
#!/usr/bin/env bash
set -euo pipefail
edge=''
[[ ! -f "$SIMULATED_RELEASE_STATE/edge" ]] || edge=$(cat "$SIMULATED_RELEASE_STATE/edge")
if [[ ${SIMULATE_RELEASE:-success} == endpoint-fails && $edge == *dddddddd* ]]; then exit 40; fi
exit 0
SH
chmod 0700 "$fakebin/docker" "$fakebin/curl"

backend_digest="sha256:$(printf 'c%.0s' {1..64})"
frontend_digest="sha256:$(printf 'd%.0s' {1..64})"
clamav_digest="sha256:$(printf 'f%.0s' {1..64})"
run_release() {
  mkdir -p "$tmp/release-state"
  rm -f "$tmp/release-state/backend" "$tmp/release-state/edge" "$tmp/release-state/clamav" "$tmp/release-state/release-started"
  env SIMULATED_RELEASE_STATE="$tmp/release-state" SIMULATE_RELEASE="${1:-success}" SIMULATE_BACKUP_FAILURE="${2:-0}" TMPDIR="$tmp/tmp" \
    LICITAHUB_ENV_FILE="${RELEASE_TEST_ENV_FILE:-$tmp/production.env}" LICITAHUB_COMPOSE_FILE="$tmp/compose.yml" \
    bash "$release_dir/deploy-release.sh" "$backend_digest" "$frontend_digest" "$clamav_digest"
}
if output=$(run_release success 2>&1); then
  [[ "$output" == *"Release health checks passed"* ]] || fail "success scenario lacked success evidence"
  pass "deploy-release completes a simulated healthy deployment"
else
  fail "deploy-release success simulation failed: $output; docker calls: $(cat "$tmp/docker.trace" 2>/dev/null || true)"
fi
cp "$tmp/production.env" "$tmp/production-azure.env"
sed -i 's/^UPLOAD_TO_OCI=true$/UPLOAD_TO_OCI=false/; s/^UPLOAD_TO_AZURE=false$/UPLOAD_TO_AZURE=true/' "$tmp/production-azure.env"
if output=$(RELEASE_TEST_ENV_FILE="$tmp/production-azure.env" run_release success 2>&1); then
  [[ "$output" == *"Release health checks passed"* ]] || fail "Azure backup simulation lacked success evidence"
  pass "deploy-release accepts an Azure Blob off-host backup using synthetic configuration"
else
  fail "deploy-release Azure backup simulation failed: $output"
fi
for scenario in clamav-up-fails clamav-health-fails backend-up-fails backend-health-fails edge-up-fails edge-health-fails endpoint-fails; do
  if output=$(run_release "$scenario" 2>&1); then fail "deploy-release accepted $scenario"; fi
  [[ "$output" == *"restoring the previously recorded"* ]] || fail "deploy-release did not roll back $scenario"
  backend=$(cat "$tmp/release-state/backend")
  edge=$(cat "$tmp/release-state/edge")
  clamav=$(cat "$tmp/release-state/clamav")
  [[ "$backend" == *aaaaaaaa* && "$edge" == *bbbbbbbb* && "$clamav" == *eeeeeeee* ]] || fail "rollback did not restore all image references for $scenario"
  [[ "$output" == *"Previous application images are healthy again"* ]] || fail "rollback health was not checked for $scenario"
  pass "deploy-release restores and verifies the previous images for $scenario"
done
if output=$(run_release rollback-fails 2>&1); then fail "deploy-release reported success after rollback health failed"; fi
[[ "$output" == *"Automatic image rollback did not pass every health check"* ]] || fail "rollback failure was not reported"
pass "deploy-release reports failed rollback health without claiming success"
if output=$(run_release success 1 2>&1); then fail "deploy-release accepted a failed pre-release backup"; fi
[[ "$output" == *"Required pre-release backup failed"* ]] || fail "backup failure was not reported"
[[ ! -e "$tmp/release-state/backend" && ! -e "$tmp/release-state/edge" ]] || fail "backup failure activated release images"
pass "deploy-release refuses activation when the simulated backup fails"
if output=$(env SIMULATED_RELEASE_STATE="$tmp/release-state" SIMULATE_RELEASE=success TMPDIR="$tmp/tmp" \
    LICITAHUB_ENV_FILE="$tmp/production.env" LICITAHUB_COMPOSE_FILE="$tmp/compose.yml" \
    bash "$release_dir/deploy-release.sh" invalid invalid invalid 2>&1); then
  fail "deploy-release accepted malformed digests"
fi
pass "deploy-release rejects malformed digests before service changes"

echo "All operational safety tests passed using command mocks; no real Docker daemon or device was used."
