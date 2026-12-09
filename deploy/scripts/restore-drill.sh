#!/usr/bin/env bash
set -euo pipefail
umask 077

: "${BACKUP_PASSPHRASE_FILE:?Set BACKUP_PASSPHRASE_FILE}"
: "${RESTORE_DATABASE:?Set RESTORE_DATABASE to a newly created disposable database}"
: "${PGHOST:?Set PGHOST to the disposable database host}"
: "${PGPASSFILE:?Set PGPASSFILE to protected credentials for the disposable database}"
[[ "$RESTORE_DATABASE" =~ ^licitahub_restore_[a-zA-Z0-9_]+$ ]] || { echo "Restore is restricted to licitahub_restore_* databases" >&2; exit 2; }
case "$PGHOST" in localhost|127.0.0.1|::1) ;; *) echo "Restore drills must target a local disposable PostgreSQL service" >&2; exit 2 ;; esac
[[ -r "$PGPASSFILE" && -r "$BACKUP_PASSPHRASE_FILE" ]] || { echo "Protected restore credentials are unavailable" >&2; exit 2; }

archive=${1:?Usage: restore-drill.sh /path/to/licitahub-backup.tar.gz}
[[ -r "$archive" ]] || { echo "Backup archive is unavailable" >&2; exit 2; }
work=$(mktemp -d "${TMPDIR:-/tmp}/licitahub-restore.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
tar -xzf "$archive" -C "$work"
(cd "$work" && sha256sum -c SHA256SUMS)
gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt --output "$work/database.dump" "$work/database.dump.gpg"
gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt --output "$work/documents.tar.gz" "$work/documents.tar.gz.gpg"
gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt "$work/runtime-secrets.tar.gz.gpg" | tar -tzf - >/dev/null
gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt --output /dev/null "$work/production.env.gpg"
gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE" \
  --decrypt --output /dev/null "$work/compose.production.yml.gpg"
mkdir "$work/extracted"
tar -xzf "$work/documents.tar.gz" -C "$work/extracted"

table_count=$(psql --no-password -X -At -d "$RESTORE_DATABASE" -c \
  "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND c.relkind IN ('r','p','v','m','S','f')")
[[ "$table_count" == "0" ]] || { echo "Refusing to restore over a non-empty disposable database" >&2; exit 2; }
pg_restore --no-password --exit-on-error --no-owner --no-privileges --dbname="$RESTORE_DATABASE" "$work/database.dump"

psql --no-password -X -At -F '|' -d "$RESTORE_DATABASE" -c \
  "SELECT storage_key::text,sha256,byte_size FROM licitahub.workspace_document_versions" \
  > "$work/document-rows.txt"
while IFS='|' read -r key checksum bytes; do
  [[ "$key" =~ ^[0-9a-fA-F-]{36}$ && "$checksum" =~ ^[0-9a-f]{64}$ && "$bytes" =~ ^[0-9]+$ ]] || { echo "Restored document metadata is invalid" >&2; exit 3; }
  file="$work/extracted/private-documents/quarantine/$key"
  [[ -f "$file" && "$(stat -c %s "$file")" == "$bytes" ]] || { echo "A referenced document file is missing or has a different size" >&2; exit 3; }
  [[ "$(sha256sum "$file" | cut -d ' ' -f 1)" == "$checksum" ]] || { echo "A referenced document checksum does not match" >&2; exit 3; }
done < "$work/document-rows.txt"

echo "Database, encrypted configuration integrity, and referenced file checksums passed in disposable database $RESTORE_DATABASE; the database was left intact for review."
