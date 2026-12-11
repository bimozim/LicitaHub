#!/bin/sh
set -eu

checks=${FRESHCLAM_CHECKS:-12}
case "$checks" in
  ''|*[!0-9]*) echo "FRESHCLAM_CHECKS must be an integer from 1 to 50." >&2; exit 2 ;;
esac
if [ "$checks" -lt 1 ] || [ "$checks" -gt 50 ]; then
  echo "FRESHCLAM_CHECKS must be an integer from 1 to 50." >&2
  exit 2
fi

if [ ! -w /var/lib/clamav ]; then
  echo "ClamAV signature directory is not writable by the clamav user." >&2
  exit 1
fi

clamd_config=$(mktemp /tmp/clamd.XXXXXX)
cp /etc/clamav/clamd.conf "$clamd_config"

set_clamd_option() {
  name=$1
  value=$2
  case "$name" in
    TCPAddr)
      case "$value" in *[!A-Za-z0-9.:]*) echo "Invalid TCPAddr value." >&2; exit 2 ;; esac
      ;;
    MaxFileSize|StreamMaxLength)
      case "$value" in *[!0-9KkMmGg]*) echo "Invalid $name value." >&2; exit 2 ;; esac
      ;;
    *) echo "Unsupported ClamAV setting." >&2; exit 2 ;;
  esac

  updated_config=$(mktemp /tmp/clamd.XXXXXX)
  awk -v key="$name" -v value="$value" '
    BEGIN { pattern = "^#?" key "[[:space:]]"; found = 0 }
    $0 ~ pattern {
      if (!found) print key " " value
      found = 1
      next
    }
    { print }
    END { if (!found) print key " " value }
  ' "$clamd_config" > "$updated_config"
  mv "$updated_config" "$clamd_config"
}

if [ -n "${CLAMD_CONF_TCPAddr:-}" ]; then
  set_clamd_option TCPAddr "$CLAMD_CONF_TCPAddr"
fi
if [ -n "${CLAMD_CONF_MaxFileSize:-}" ]; then
  set_clamd_option MaxFileSize "$CLAMD_CONF_MaxFileSize"
fi
if [ -n "${CLAMD_CONF_StreamMaxLength:-}" ]; then
  set_clamd_option StreamMaxLength "$CLAMD_CONF_StreamMaxLength"
fi

freshclam --checks="$checks" --daemon --foreground --stdout &
freshclam_pid=$!
clamd --foreground --config-file="$clamd_config" &
clamd_pid=$!

stop_children() {
  kill -TERM "$clamd_pid" "$freshclam_pid" 2>/dev/null || true
  wait "$clamd_pid" 2>/dev/null || true
  wait "$freshclam_pid" 2>/dev/null || true
  rm -f "$clamd_config"
}
trap stop_children EXIT HUP INT TERM

while kill -0 "$clamd_pid" 2>/dev/null; do
  if ! kill -0 "$freshclam_pid" 2>/dev/null; then
    echo "FreshClam updater exited unexpectedly; stopping ClamAV." >&2
    exit 1
  fi
  sleep 2 &
  wait "$!" || true
done

wait "$clamd_pid"
