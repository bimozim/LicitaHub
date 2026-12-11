#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd "$(dirname "$0")/../../.." && pwd)
tf_main="$repo_root/terraform/azure/main.tf"
tf_vars="$repo_root/terraform/azure/variables.tf"
runbook="$repo_root/deploy/scripts/azure-vm-schedule.ps1"
workflow="$repo_root/.github/workflows/azure-vm-lifecycle.yml"
unit="$repo_root/deploy/systemd/azure/licitahub-compose.service"
private_unit="$repo_root/deploy/systemd/azure/licitahub-private-homologation.service"
lifecycle="$repo_root/deploy/scripts/azure-vm-lifecycle.py"
backup_maintenance="$repo_root/deploy/scripts/backup-maintenance.sh"
backup_script="$repo_root/deploy/scripts/backup.sh"
network_guard="$repo_root/deploy/scripts/azure-vm-network-guard.py"
network_guard_unit="$repo_root/deploy/systemd/azure/licitahub-network-guard.service"
network_guard_timer="$repo_root/deploy/systemd/azure/licitahub-network-guard.timer"
backup_unit="$repo_root/deploy/systemd/azure/licitahub-backup.service"
backup_timer="$repo_root/deploy/systemd/azure/licitahub-backup.timer"
deallocate_unit="$repo_root/deploy/systemd/licitahub-vm-deallocate.service"
deallocate_timer="$repo_root/deploy/systemd/licitahub-vm-deallocate.timer"

fail() { printf 'FAIL: %s\n' "$*" >&2; exit 1; }
pass() { printf 'PASS: %s\n' "$*"; }
contains() { grep -Fq -- "$2" "$1" || fail "$1 is missing required safety contract: $2"; }

[[ -f "$runbook" ]] || fail "Azure VM schedule runbook is missing"
contains "$tf_vars" 'default     = "Standard_E2_v4"'
contains "$tf_vars" 'default     = "spaincentral"'
contains "$tf_vars" 'default = 64'
contains "$tf_vars" 'default = 128'
contains "$tf_vars" 'default     = false'
contains "$repo_root/terraform/azure/versions.tf" 'resource_provider_registrations = "none"'
contains "$tf_main" 'azurerm_dev_test_global_vm_shutdown_schedule'
contains "$tf_main" 'daily_recurrence_time = "2000"'
contains "$tf_main" 'timezone              = "Central Brazilian Standard Time"'
contains "$tf_vars" 'native_shutdown_schedule_preflight_passed'
contains "$tf_vars" 'default     = false'
contains "$tf_vars" 'vm_self_deallocation_preflight_passed'
contains "$tf_main" 'Microsoft.DevTestLab/schedules não lista esta região'
contains "$tf_main" 'var.enable_native_vm_shutdown_schedule ? 1 : 0'
contains "$tf_main" 'Microsoft.Compute/virtualMachines/deallocate/action'
contains "$tf_main" 'scope              = azurerm_linux_virtual_machine.licitahub.id'
contains "$tf_main" 'var.enable_vm_self_deallocation && var.vm_self_deallocation_preflight_passed'
contains "$workflow" "vars.AZURE_VM_CONTROL_ENABLED == 'true'"
contains "$workflow" 'id-token: write'
contains "$workflow" 'azure/login@a457da9ea143d694b1b9c7c869ebb04ebe844ef5'
contains "$workflow" "cron: '45 9 * * *'"
contains "$workflow" "cron: '30 0 * * *'"
contains "$workflow" "cron: '50 0 * * *'"
contains "$workflow" 'confirm_deallocation'
contains "$workflow" "az vm \"\$action\" --ids"
contains "$workflow" 'PowerState/deallocated'
contains "$workflow" "Refusing deallocation before the backup grace period or during public hours"
contains "$workflow" 'CONFIRM_DEALLOCATION'
contains "$runbook" "Connect-AzAccount -Identity"
contains "$runbook" "ValidateSet('start', 'deallocate')"
contains "$runbook" 'powerstate/deallocated'
contains "$runbook" 'Invoke-AzVMRunCommand'
contains "$runbook" 'LICITAHUB_HEALTH_OK'
contains "$runbook" 'AddHours(10)'
contains "$runbook" 'remainingSeconds = [math]::Floor'
contains "$runbook" 'Health check did not pass'
contains "$unit" 'RequiresMountsFor=/srv/licitahub-data'
contains "$unit" 'up -d --wait --wait-timeout 600'
contains "$unit" 'check-start-window'
contains "$lifecycle" 'IMDS = "http://169.254.169.254/metadata"'
contains "$lifecycle" 'identity/oauth2/token?'
contains "$lifecycle" 'PowerState/deallocated'
contains "$lifecycle" 'MAX_ATTEMPTS = 3'
contains "$lifecycle" 'Retry-After'
contains "$lifecycle" 'label=com.docker.compose.service'
contains "$lifecycle" 'Compose containers remain active; refusing Azure deallocation'
contains "$lifecycle" 'BACKUP_SHUTDOWN_DEADLINE = local_time(20, 15)'
contains "$backup_maintenance" 'Skipping backend restart because the approved service window or synchronized clock is unavailable'
contains "$deallocate_unit" 'deallocate-if-outside-window'
contains "$deallocate_timer" 'OnUnitActiveSec=5min'
contains "$network_guard" '169.254.169.254/32'
contains "$network_guard" '--dst-type'
contains "$network_guard" 'RAW_HTTP_RULE'
contains "$network_guard" 'def early_lockdown(self)'
contains "$network_guard" 'America/Campo_Grande'
contains "$network_guard_unit" 'licitahub-vm-network-guard.py'
contains "$network_guard_timer" 'OnUnitActiveSec=1min'
contains "$repo_root/deploy/systemd/azure/docker-network-lockdown.conf" 'ExecStartPre='
contains "$backup_unit" 'TimeoutStopSec=2m'
contains "$backup_unit" 'check-start-window'
contains "$backup_timer" '13:00:00 America/Campo_Grande'
contains "$backup_timer" 'Persistent=false'
contains "$backup_maintenance" 'LICITAHUB_BACKUP_RESTART_GUARD'
contains "$backup_script" "bundle_stage=\"\$stage/licitahub-\$timestamp.tar.gz\""
contains "$backup_script" "mv -- \"\$bundle_stage\" \"\$bundle\""
contains "$tf_vars" 'public_ingress_guard_preflight_passed'
contains "$tf_main" 'var.public_ingress_guard_preflight_passed'
contains "$repo_root/deploy/server/azure-cloud-init.yaml.tftpl" 'content: "false"'
contains "$repo_root/deploy/server/azure-cloud-init.yaml.tftpl" 'licitahub-backup.timer'
if grep -Fq 'systemctl, enable, --now, licitahub-backup.timer' "$repo_root/deploy/server/azure-cloud-init.yaml.tftpl"; then
  fail "Backup timer must remain disabled until local secrets, destination and restore drill are confirmed"
fi
contains "$private_unit" 'compose.private-homologation.yml'
contains "$private_unit" 'up -d --wait --wait-timeout 900'
contains "$private_unit" 'private-homologation.env'
contains "$runbook" '127.0.0.1:18080/healthz'
contains "$runbook" 'licitahub-private-homologation.service'

if grep -Eq '^[[:space:]]*network_mode:[[:space:]]*host([[:space:]]|$)' "$repo_root/compose.production.yml" "$repo_root/compose.private-homologation.yml"; then
  fail "Host network mode would bypass container forwarding isolation for IMDS"
fi

if grep -Fq 'azurerm_automation_' "$tf_main"; then
  fail "Azure Automation must not be configured for this subscription policy"
fi

pass "Spain Central and E2_v4 are defaults; native DevTestLab shutdown remains gated by region and live preflight"
pass "Guest deallocation has a 20:15 backup cap, bounded retries, IMDS isolation, and requires external power-state confirmation"
pass "GitHub OIDC lifecycle remains opt-in, scheduled after backup grace, and rejects delayed deallocation during public hours"
pass "legacy runbook safety tests remain, but Azure Automation is absent from the Spain Central Terraform graph"
pass "Azure Compose startup requires mounted persistent data and firewall guard; public ingress opens only after health and time checks"
