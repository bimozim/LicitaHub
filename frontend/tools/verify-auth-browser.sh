#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/../.."
run_dir="$(mktemp -d)"
screenshot_dir="${LICITAHUB_SCREENSHOT_DIR:-$PWD/frontend/.artifacts/prompt036c}"
mkdir -p "$screenshot_dir"
db_id=""
mail_id=""
rabbit_id=""
pids=()
cleanup() {
  for process in "${pids[@]}"; do
    kill "$process" 2>/dev/null || true
    wait "$process" 2>/dev/null || true
  done
  if [[ -n "$db_id" ]]; then docker stop "$db_id" >/dev/null; fi
  if [[ -n "$mail_id" ]]; then docker stop "$mail_id" >/dev/null; fi
  if [[ -n "$rabbit_id" ]]; then docker stop "$rabbit_id" >/dev/null; fi
  printf '\nLogs: %s\n' "$run_dir"
}
trap cleanup EXIT

frontend_port="${BROWSER_SMOKE_FRONTEND_PORT:-14200}"
backend_port="${BROWSER_SMOKE_BACKEND_PORT:-18080}"
health_port="${BROWSER_SMOKE_HEALTH_PORT:-18081}"
origin="http://127.0.0.1:$frontend_port"
jar="backend/target/licitahub-0.1.0.jar"
fixture_password="browser-local-fixture"
test -f "$jar"
test -f frontend/node_modules/@angular/cli/bin/ng.js

db_id="$(docker run --rm -d -e POSTGRES_PASSWORD="$fixture_password" -p 127.0.0.1::5432 postgres:17.12)"
mail_id="$(docker run --rm -d -p 127.0.0.1::1025 -p 127.0.0.1::8025 axllent/mailpit:v1.34.1)"
rabbit_id="$(docker run --rm -d -e RABBITMQ_DEFAULT_USER=browser_user -e RABBITMQ_DEFAULT_PASS=browser_fixture_password \
  -e RABBITMQ_DEFAULT_VHOST=licitahub -p 127.0.0.1::5672 rabbitmq:4.2.9-alpine)"
db_port="$(docker port "$db_id" 5432/tcp | cut -d: -f2)"
smtp_port="$(docker port "$mail_id" 1025/tcp | cut -d: -f2)"
mail_url="http://$(docker port "$mail_id" 8025/tcp)"
rabbit_port="$(docker port "$rabbit_id" 5672/tcp | cut -d: -f2)"

for attempt in {1..20}; do
  if docker exec "$db_id" pg_isready -h 127.0.0.1 -U postgres >/dev/null; then break; fi
  sleep 1
done
for attempt in {1..30}; do
  if docker exec "$rabbit_id" rabbitmq-diagnostics -q ping >/dev/null; then break; fi
  sleep 1
done

POSTGRES_PORT="$db_port" POSTGRES_DB=postgres POSTGRES_USER=postgres POSTGRES_PASSWORD="$fixture_password" \
LICITAHUB_DOCUMENT_STORAGE_PATH="$run_dir/private-documents" \
LICITAHUB_DEV_SMTP_HOST=127.0.0.1 LICITAHUB_DEV_SMTP_PORT="$smtp_port" LICITAHUB_DEV_SMTP_AUTH=false \
LICITAHUB_DEV_SMTP_STARTTLS_ENABLE=false LICITAHUB_DEV_SMTP_STARTTLS_REQUIRED=false \
AUTH_MAIL_FROM='LicitaHub <no-reply@licitahub.test>' AUTH_FRONTEND_ORIGIN="$origin" \
RABBITMQ_HOST=127.0.0.1 RABBITMQ_PORT="$rabbit_port" RABBITMQ_DEFAULT_USER=browser_user \
RABBITMQ_DEFAULT_PASS=browser_fixture_password RABBITMQ_DEFAULT_VHOST=licitahub \
DEMO_WORKSPACE_ENABLED=true \
AUTH_OUTBOX_ENCRYPTION_KEY="AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=" \
AUTH_RECOVERY_HMAC_KEY="AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=" \
  java -jar "$jar" --spring.profiles.active=dev --server.port="$backend_port" \
    --management.server.port="$health_port" > "$run_dir/java.log" 2>&1 &
pids+=("$!")

printf '{"/api/**":{"target":"http://127.0.0.1:%s"}}\n' "$backend_port" > "$run_dir/proxy.conf.json"
(cd frontend && exec node node_modules/@angular/cli/bin/ng.js serve --host 127.0.0.1 \
  --port "$frontend_port" --proxy-config "$run_dir/proxy.conf.json") > "$run_dir/angular.log" 2>&1 &
pids+=("$!")
curl -fsS --retry 180 --retry-connrefused --retry-delay 1 "http://127.0.0.1:$health_port/actuator/health"
curl -fsS --retry 180 --retry-connrefused --retry-delay 1 "$origin/api/v1/status"
printf '\n'

docker exec "$db_id" psql -U postgres -d postgres -v ON_ERROR_STOP=1 -c "
  INSERT INTO licitahub.pncp_public_procurements(id,control_number,agency_cnpj,purchase_year,purchase_sequence,
    purchase_number,modality_id,modality_name,object_text,organization_name,municipality_name,uf,estimated_total,
    proposal_close_at,published_on,source_url,raw_data)
  VALUES('00000000-0000-0000-0000-000000000027','00000000000000-1-000027/2026','00000000000000',2026,27,
    'fixture-27',6,'Fixture de teste isolado','Fixture sintético local para teste de monitoramento de software',
    'Órgão fictício de teste','Campo Grande','MS',5000,now()+interval '10 days',current_date,NULL,
    '{\"testFixture\":true,\"notGovernmentData\":true}'::jsonb)
  ON CONFLICT (control_number) DO NOTHING"

"${CHROME_BIN:-google-chrome}" --headless --disable-gpu --no-first-run --no-default-browser-check \
  --remote-debugging-port=0 --user-data-dir="$run_dir/chrome" about:blank > "$run_dir/chrome.log" 2>&1 &
pids+=("$!")
LICITAHUB_SCREENSHOT_DIR="$screenshot_dir" BROWSER_SMOKE_SKIP_EXTERNAL_PNCP="${BROWSER_SMOKE_SKIP_EXTERNAL_PNCP:-0}" \
  node frontend/tools/auth-browser-smoke.mjs "$run_dir/chrome" "$origin" "$mail_url"
docker exec "$db_id" psql -U postgres -XAt -c \
  'SELECT version,success FROM licitahub.flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank'
docker exec "$db_id" psql -U postgres -XAt -c \
  'SELECT event_type FROM licitahub.security_events ORDER BY occurred_at'
