#!/usr/bin/env bash
set -euo pipefail
image=${1:-licitahub/frontend:ci}
repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
# Docker Desktop only bind-mounts shared paths; keep this short-lived fixture
# under the repository so the local daemon can read it.
work=$(mktemp -d "$repo_root/.nginx-validation.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
install -d -m 0700 "$work/certs/live/example.invalid"
openssl req -x509 -newkey rsa:2048 -nodes -keyout "$work/certs/live/example.invalid/privkey.pem" \
  -out "$work/certs/live/example.invalid/fullchain.pem" -subj /CN=example.invalid -days 1 >/dev/null 2>&1
chmod 0644 "$work/certs/live/example.invalid/privkey.pem"
chmod 0755 "$work/certs" "$work/certs/live" "$work/certs/live/example.invalid"
docker run --rm --add-host backend:127.0.0.1 \
  -e LICITAHUB_DOMAIN=example.invalid -e NGINX_ENVSUBST_FILTER='^LICITAHUB_' \
  -v "$work/certs:/etc/letsencrypt:ro" \
  -v "$work/certs/live/example.invalid/privkey.pem:/run/secrets/tls_private_key:ro" \
  --entrypoint /docker-entrypoint.sh "$image" nginx -t
