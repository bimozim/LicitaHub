#!/usr/bin/env bash
set -Eeuo pipefail

image=${1:?Usage: clamav-image-smoke.sh IMAGE}
container="licitahub-clamav-smoke-${RANDOM}-${RANDOM}"
eicar='X5O!P%@AP[4\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*'
cleanup() {
  docker rm --force "$container" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker run --detach --rm --memory=2g --name "$container" "$image" >/dev/null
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
