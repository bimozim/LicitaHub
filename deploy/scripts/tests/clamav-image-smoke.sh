#!/usr/bin/env bash
set -Eeuo pipefail

image=${1:?Usage: clamav-image-smoke.sh IMAGE}
container="licitahub-clamav-smoke-${RANDOM}-${RANDOM}"
volume="licitahub-clamav-smoke-${RANDOM}-${RANDOM}"
eicar='X5O!P%@AP[4\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*'
cleanup() {
  docker rm --force "$container" >/dev/null 2>&1 || true
  docker volume rm "$volume" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker volume create "$volume" >/dev/null
docker run --detach --rm --memory=2g --name "$container" \
  --volume "$volume:/var/lib/clamav" \
  --env CLAMD_CONF_TCPAddr=0.0.0.0 \
  --env CLAMD_CONF_MaxFileSize=20M \
  --env CLAMD_CONF_StreamMaxLength=20M \
  --env FRESHCLAM_CHECKS=12 \
  "$image" >/dev/null
if [[ $(docker exec "$container" id -u) == 0 ]]; then
  echo "ClamAV is running as root." >&2
  exit 1
fi
docker exec "$container" sh -c '[ -w /var/lib/clamav ]' || {
  echo "ClamAV signature volume is not writable by its runtime user." >&2
  exit 1
}
ready=0
for _ in {1..360}; do
  if docker exec "$container" clamdscan --ping=1 --no-summary /dev/null >/dev/null 2>&1; then
    ready=1
    break
  fi
  if [[ $(docker inspect --format '{{.State.Running}}' "$container") != true ]]; then
    echo "ClamAV candidate exited before becoming ready." >&2
    exit 1
  fi
  sleep 5
done

if ! docker exec "$container" pgrep -x freshclam >/dev/null 2>&1; then
  echo "FreshClam signature updater is not running." >&2
  exit 1
fi
if (( ! ready )); then
  echo "ClamAV candidate did not become ready within 30 minutes." >&2
  exit 1
fi

printf '%s' "$eicar" | docker exec --interactive "$container" sh -c 'cat > /tmp/eicar.test'
if output=$(docker exec "$container" clamdscan --no-summary /tmp/eicar.test 2>&1); then
  echo "ClamAV did not detect the synthetic EICAR test file." >&2
  exit 1
fi
[[ "$output" == *Eicar-Test-Signature*FOUND* ]] || {
  echo "ClamAV returned an unexpected result for the synthetic EICAR test." >&2
  exit 1
}

printf 'LicitaHub ClamAV benign smoke test\n' | docker exec --interactive "$container" sh -c 'cat > /tmp/benign.test'
output=$(docker exec "$container" clamdscan --no-summary /tmp/benign.test 2>&1) || {
  echo "ClamAV rejected the synthetic benign test file." >&2
  exit 1
}
[[ "$output" == *OK* ]] || {
  echo "ClamAV did not mark the synthetic benign file clean." >&2
  exit 1
}

echo "Disposable ClamAV test passed: signatures loaded, EICAR detected, benign file clean."
