#!/usr/bin/env bash
set -euo pipefail

fail() { echo "$*" >&2; exit 2; }
require_command() { command -v "$1" >/dev/null 2>&1 || fail "Required safety tool is unavailable: $1"; }
check_device_tree() {
  python3 - "$@" <<'PY'
import json, pathlib, sys
tree=json.loads(sys.argv[1]).get("blockdevices", [])
root_ancestry=set(sys.argv[2].split())
docker_ancestry=set(sys.argv[3].split())
selected=pathlib.Path(sys.argv[4]).resolve()
if len(tree) != 1:
    raise SystemExit("Block device inspection returned an ambiguous result")
node=tree[0]
if pathlib.Path(node.get("name", "")).resolve() != selected:
    raise SystemExit("Block device inspection did not match the selected device")
if node.get("type") != "disk":
    raise SystemExit("Only a whole, independent disk can be prepared")
if node.get("children"):
    raise SystemExit("The selected disk has partitions or dependent devices")
if node.get("mountpoints") and any(node["mountpoints"]):
    raise SystemExit("The selected disk or a partition is mounted")
fstype=(node.get("fstype") or "").lower()
if fstype:
    raise SystemExit("The selected disk already contains a filesystem or storage signature")
major_minor=node.get("maj:min")
if not major_minor:
    raise SystemExit("The selected disk has no verifiable device identity")
if major_minor in root_ancestry:
    raise SystemExit("The selected disk backs the operating-system root")
if major_minor in docker_ancestry:
    raise SystemExit("The selected disk backs Docker's current data-root")
if node.get("type") in {"lvm", "raid", "crypt", "mpath"}:
    raise SystemExit("The selected disk belongs to a managed or layered storage device")
print(major_minor)
PY
}
confirm_blank_device() {
  [[ "${DATA_VOLUME_CONFIRMATION:-}" == "I_CONFIRM_FORMAT:$1" ]]
}
check_block_dependencies() {
  local kname=$1 sysroot=${2:-/sys/class/block}
  local holders="$sysroot/$kname/holders" slaves="$sysroot/$kname/slaves"
  [[ -d "$holders" && -d "$slaves" ]] || return 1
  ! compgen -G "$holders/*" >/dev/null && ! compgen -G "$slaves/*" >/dev/null
}

if [[ "${BASH_SOURCE[0]}" != "$0" ]]; then return 0; fi

: "${DATA_DEVICE:?Set DATA_DEVICE to the verified cloud block-volume device path}"
: "${DATA_VOLUME_CONFIRMATION:?Set DATA_VOLUME_CONFIRMATION to confirm the exact blank device}"
for tool in realpath python3 grep; do require_command "$tool"; done

# Establish that Docker is reachable before interpreting any empty result as an empty host.
require_command docker
docker_root=$(docker info --format '{{.DockerRootDir}}') || fail "Docker daemon is inaccessible; refusing to inspect or change storage"
[[ -n "$docker_root" && -d "$docker_root" ]] || fail "Docker data-root is missing or cannot be verified"
docker_root=$(realpath -e -- "$docker_root") || fail "Docker data-root cannot be resolved"
target_root=/srv/licitahub-data/docker
target_root_resolved=$(realpath -m -- "$target_root") || fail "Target Docker data-root cannot be resolved"
[[ "$docker_root" != "$target_root_resolved" ]] || fail "Docker already uses the target data-root; refusing to switch storage"

containers=$(docker ps -aq --no-trunc) || fail "Could not verify Docker containers"
images=$(docker image ls -aq --no-trunc) || fail "Could not verify Docker images"
volumes=$(docker volume ls -q) || fail "Could not verify Docker volumes"
networks=$(docker network ls --filter type=custom -q) || fail "Could not verify custom Docker networks"
build_cache=$(docker builder du --format '{{.ID}}') || fail "Could not verify Docker build cache"
[[ -z "$containers" && -z "$images" && -z "$volumes" && -z "$networks" && -z "$build_cache" ]] || \
  fail "Docker contains containers, images, volumes, custom networks, or build cache; refusing to hide existing data"

[[ -b "$DATA_DEVICE" ]] || fail "DATA_DEVICE is not an accessible block device"
require_command lsblk
require_command findmnt
require_command wipefs
require_command swapon
device=$(realpath -e -- "$DATA_DEVICE") || fail "DATA_DEVICE cannot be resolved"
[[ -b "$device" ]] || fail "Resolved DATA_DEVICE is not a block device"

device_tree=$(lsblk --json --paths --output NAME,TYPE,FSTYPE,MOUNTPOINTS,MAJ:MIN "$device") || \
  fail "Could not inspect the device and its partitions"
root_source=$(findmnt --evaluate --noheadings --output SOURCE --target /) || \
  fail "Could not identify the operating-system root device"
[[ -b "$root_source" ]] || fail "Operating-system root is not resolvable to a block device; refusing an inconclusive device check"
root_ancestry=$(lsblk --inverse --noheadings --raw --output MAJ:MIN "$root_source") || \
  fail "Could not inspect devices backing the operating-system root"
docker_mount_source=$(findmnt --evaluate --noheadings --output SOURCE --target "$docker_root") || \
  fail "Could not identify the device backing Docker's current data-root"
[[ -b "$docker_mount_source" ]] || fail "Docker data-root backing device is inconclusive"
docker_ancestry=$(lsblk --inverse --noheadings --raw --output MAJ:MIN "$docker_mount_source") || \
  fail "Could not inspect devices backing Docker's current data-root"
swap_devices=$(swapon --show --noheadings --raw --output NAME) || fail "Could not inspect active swap devices"

device_facts=$(check_device_tree "$device_tree" "$root_ancestry" "$docker_ancestry" "$device") || \
  fail "The selected disk is mounted, contains data, backs the OS/Docker, is layered, or could not be verified"

# Check active swap, holders, RAID/LVM signatures and all filesystem signatures without writing.
while IFS= read -r swap; do
  [[ -n "$swap" && -b "$swap" ]] || continue
  swap_ancestry=$(lsblk --inverse --noheadings --raw --output MAJ:MIN "$swap") || \
    fail "Could not inspect an active swap device"
  if grep -Fxq -- "$device_facts" <<<"$swap_ancestry"; then fail "The selected disk backs active swap"; fi
done <<<"$swap_devices"
kname=$(lsblk --noheadings --raw --output KNAME "$device") || fail "Could not identify the kernel device name"
[[ -n "$kname" && "$kname" != *$'\n'* ]] || fail "Kernel device name is ambiguous"
check_block_dependencies "$kname" || fail "Block dependency checks were inconclusive or found active holder/slave devices"
wipe_signatures=$(wipefs --no-act --json "$device") || fail "Could not inspect on-disk signatures"
signature_count=$(python3 -c 'import json,sys; d=json.load(sys.stdin); print(len(d.get("signatures", [])))' <<<"$wipe_signatures") || \
  fail "On-disk signature inspection returned an invalid result"
[[ "$signature_count" == "0" ]] || fail "The selected disk contains existing data signatures"

expected_confirmation="I_CONFIRM_FORMAT:$device"
confirm_blank_device "$device" || \
  fail "Confirmation must exactly identify the blank device: $expected_confirmation"
for tool in systemctl mkfs.ext4 install mount blkid; do require_command "$tool"; done

[[ ! -e /srv/licitahub-data && ! -L /srv/licitahub-data ]] || \
  fail "Target mountpoint already exists; inspect it manually before proceeding"

# No system mutation occurs above this point. Formatting and mounting require all checks to pass.
docker_stopped=1
restart_docker() { [[ "${docker_stopped:-0}" == 0 ]] || systemctl start docker.socket docker.service; }
trap restart_docker EXIT
systemctl stop docker.socket docker.service
mkfs.ext4 -m 1 -L licitahub-data "$device"
install -d -m 0750 /srv/licitahub-data
mount -o noatime,nosuid,nodev "$device" /srv/licitahub-data
volume_uuid=$(blkid -o value -s UUID "$device") || fail "Could not read the new filesystem UUID"
[[ -n "$volume_uuid" ]] || fail "The new filesystem UUID is empty"
grep -q "^UUID=$volume_uuid /srv/licitahub-data " /etc/fstab || \
  printf 'UUID=%s /srv/licitahub-data ext4 defaults,noatime,nosuid,nodev 0 2\n' "$volume_uuid" >> /etc/fstab
install -d -m 0750 /srv/licitahub-data/docker /srv/licitahub-data/documents /srv/licitahub-data/clamav /srv/licitahub-data/backups /srv/licitahub-data/postgres /srv/licitahub-data/rabbitmq
python3 -c 'import json,os,pathlib,sys; p=pathlib.Path(sys.argv[1]); d=json.loads(p.read_text()) if p.exists() else {}; d["data-root"]="/srv/licitahub-data/docker"; t=p.with_suffix(".json.new"); t.write_text(json.dumps(d,sort_keys=True,indent=2)+"\n"); os.chmod(t,0o644); os.replace(t,p)' /etc/docker/daemon.json
install -d -m 0755 /etc/systemd/system/docker.service.d
cat > /etc/systemd/system/docker.service.d/10-licitahub-data-root.conf <<'EOF'
[Unit]
RequiresMountsFor=/srv/licitahub-data

[Service]
ExecStartPre=/usr/bin/mountpoint -q /srv/licitahub-data
EOF
systemctl daemon-reload
systemctl start docker.socket docker.service
docker_stopped=0
docker info --format '{{.DockerRootDir}}' | grep -Fx /srv/licitahub-data/docker >/dev/null || \
  fail "Docker did not adopt the verified data-root"
echo "Verified new blank data volume mounted at /srv/licitahub-data and Docker uses its dedicated data-root."
