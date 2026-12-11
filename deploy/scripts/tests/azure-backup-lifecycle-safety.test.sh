#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd "$(dirname "$0")/../../.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT

mkdir -p "$tmp/bin" "$tmp/scripts"
cp "$repo_root/deploy/scripts/backup-maintenance.sh" "$tmp/scripts/backup-maintenance.sh"
cat > "$tmp/scripts/backup.sh" <<'SH'
#!/usr/bin/env bash
exit 0
SH
chmod 0700 "$tmp/scripts/backup.sh"

cat > "$tmp/bin/docker" <<'SH'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$DOCKER_LOG"
SH
chmod 0700 "$tmp/bin/docker"

cat > "$tmp/bin/systemctl" <<'SH'
#!/usr/bin/env bash
if [[ "$1" == show ]]; then
  printf '%s\n' "${TEST_SYSTEMD_INVOCATION_ID:-}"
elif [[ "$1" == is-active ]]; then
  [[ "${TEST_SYSTEMD_ACTIVE:-false}" == true ]]
else
  exit 1
fi
SH
chmod 0700 "$tmp/bin/systemctl"

cat > "$tmp/guard-deny" <<'SH'
#!/usr/bin/env bash
exit 1
SH
cat > "$tmp/guard-allow" <<'SH'
#!/usr/bin/env bash
exit 0
SH
chmod 0700 "$tmp/guard-deny" "$tmp/guard-allow"

export PATH="$tmp/bin:$PATH"
export DOCKER_LOG="$tmp/docker.log"
export LICITAHUB_ENV_FILE="$tmp/production.env"
export LICITAHUB_COMPOSE_FILE="$tmp/compose.yml"
export BACKUP_PASSPHRASE_FILE="$tmp/passphrase"
touch "$LICITAHUB_ENV_FILE" "$LICITAHUB_COMPOSE_FILE" "$BACKUP_PASSPHRASE_FILE"

: > "$DOCKER_LOG"
if env -u INVOCATION_ID LICITAHUB_BACKUP_REQUIRE_SYSTEMD=true "$tmp/scripts/backup-maintenance.sh" >/dev/null 2>&1; then
  echo "backup maintenance accepted an untracked direct invocation" >&2
  exit 1
fi
[[ ! -s "$DOCKER_LOG" ]] || { echo "untracked backup invocation stopped the backend" >&2; exit 1; }
echo 'PASS: Azure backup rejects direct invocation outside its tracked systemd unit'

if env INVOCATION_ID=forged-id TEST_SYSTEMD_INVOCATION_ID=real-id TEST_SYSTEMD_ACTIVE=true \
  LICITAHUB_BACKUP_REQUIRE_SYSTEMD=true "$tmp/scripts/backup-maintenance.sh" >/dev/null 2>&1; then
  echo "backup maintenance accepted a forged systemd invocation id" >&2
  exit 1
fi
[[ ! -s "$DOCKER_LOG" ]] || { echo "forged backup invocation stopped the backend" >&2; exit 1; }
echo 'PASS: Azure backup rejects an invocation id not owned by the active systemd unit'

TEST_SYSTEMD_INVOCATION_ID=tracked-id TEST_SYSTEMD_ACTIVE=true INVOCATION_ID=tracked-id \
  LICITAHUB_BACKUP_REQUIRE_SYSTEMD=true LICITAHUB_BACKUP_RESTART_GUARD="$tmp/guard-allow" \
  "$tmp/scripts/backup-maintenance.sh"
[[ "$(wc -l < "$DOCKER_LOG")" -eq 2 ]] || { echo "tracked systemd backup invocation was rejected" >&2; exit 1; }
echo 'PASS: Azure backup accepts the active tracked systemd unit invocation'

LICITAHUB_BACKUP_RESTART_GUARD="$tmp/guard-deny" "$tmp/scripts/backup-maintenance.sh" 2>"$tmp/deny.log"
[[ "$(wc -l < "$DOCKER_LOG")" -eq 3 ]] || { echo "backend restarted after outside-window guard denial" >&2; exit 1; }
grep -Fq 'stop backend' "$DOCKER_LOG"
grep -Fq 'Skipping backend restart' "$tmp/deny.log"
echo 'PASS: backup completion does not restart the backend when shutdown window or clock guard denies it'

: > "$DOCKER_LOG"
LICITAHUB_BACKUP_RESTART_GUARD="$tmp/guard-allow" "$tmp/scripts/backup-maintenance.sh"
[[ "$(wc -l < "$DOCKER_LOG")" -eq 2 ]] || { echo "backend was not restored after an allowed backup" >&2; exit 1; }
grep -Fq 'start backend' "$DOCKER_LOG"
echo 'PASS: backup completion restores the backend when the lifecycle guard allows startup'

mkdir -p "$tmp/backup-bin" "$tmp/backup-secrets" "$tmp/backup-output"
for name in database_password rabbitmq_password smtp_password jwt-private.pem jwt-public.pem tls-private-key.pem auth_recovery_hmac_key auth_outbox_encryption_key; do
  printf 'synthetic\n' > "$tmp/backup-secrets/$name"
done
printf 'synthetic\n' > "$tmp/passphrase"
printf 'synthetic\n' > "$tmp/production.env"
printf 'services: {}\n' > "$tmp/compose.production.yml"

cat > "$tmp/backup-bin/docker" <<'SH'
#!/usr/bin/env bash
printf 'synthetic-payload\n'
SH
cat > "$tmp/backup-bin/gpg" <<'SH'
#!/usr/bin/env bash
output=''
while (($#)); do
  if [[ "$1" == '--output' ]]; then output="$2"; shift 2; else shift; fi
done
if [[ -n "$output" ]]; then cat > "$output"; fi
SH
cat > "$tmp/backup-bin/tar" <<'SH'
#!/usr/bin/env bash
target=''
while (($#)); do
  if [[ "$1" == '-czf' ]]; then target="$2"; shift 2; else shift; fi
done
if [[ "$target" == '-' ]]; then printf 'synthetic-tar-payload\n'; exit 0; fi
[[ -n "$target" ]] || exit 0
if [[ "${SIMULATE_FINAL_TAR_FAILURE:-0}" == '1' ]]; then
  printf 'partial-archive\n' > "$target"
  exit 1
fi
printf 'complete-synthetic-archive\n' > "$target"
SH
chmod 0700 "$tmp/backup-bin/docker" "$tmp/backup-bin/gpg" "$tmp/backup-bin/tar"

if env PATH="$tmp/backup-bin:$PATH" \
  BACKUP_PASSPHRASE_FILE="$tmp/passphrase" BACKUP_OUTPUT_DIR="$tmp/backup-output" \
  LICITAHUB_ENV_FILE="$tmp/production.env" LICITAHUB_COMPOSE_FILE="$tmp/compose.production.yml" \
  PRODUCTION_SECRET_DIR="$tmp/backup-secrets" LICITAHUB_BACKEND_QUIESCED=1 \
  SIMULATE_FINAL_TAR_FAILURE=1 bash "$repo_root/deploy/scripts/backup.sh" >/dev/null 2>&1; then
  echo "backup script accepted a failed final archive write" >&2
  exit 1
fi
if find "$tmp/backup-output" -maxdepth 1 -type f -name 'licitahub-*.tar.gz' -print -quit | grep -q .; then
  echo "backup script published a partial archive after a simulated write failure" >&2
  exit 1
fi
echo 'PASS: interrupted final archive creation is not published as a backup'

env PATH="$tmp/backup-bin:$PATH" \
  BACKUP_PASSPHRASE_FILE="$tmp/passphrase" BACKUP_OUTPUT_DIR="$tmp/backup-output" \
  LICITAHUB_ENV_FILE="$tmp/production.env" LICITAHUB_COMPOSE_FILE="$tmp/compose.production.yml" \
  PRODUCTION_SECRET_DIR="$tmp/backup-secrets" LICITAHUB_BACKEND_QUIESCED=1 \
  bash "$repo_root/deploy/scripts/backup.sh" >/dev/null
bundle=$(find "$tmp/backup-output" -maxdepth 1 -type f -name 'licitahub-*.tar.gz' -print -quit)
[[ -n "$bundle" && -f "$bundle.sha256" ]] || { echo "completed backup and checksum were not published" >&2; exit 1; }
(cd "$tmp/backup-output" && sha256sum -c "$(basename "$bundle").sha256")
echo 'PASS: completed encrypted archive and checksum are published as a verifiable pair'
