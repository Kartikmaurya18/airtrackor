#!/usr/bin/env bash
# Restores a backup made by scripts/backup-db.sh into an EMPTY database (for example a new Neon database or a
# local test one). It does not drop anything.
#
#   DATABASE_URL='postgresql://user:password@host/emptydb?sslmode=require' BACKUP_PASSPHRASE='long secret' \
#     bash scripts/restore-db.sh backups/aerotrack-<time>.dump.enc
set -euo pipefail
: "${DATABASE_URL:?set DATABASE_URL to the empty database to restore into}"
: "${BACKUP_PASSPHRASE:?set BACKUP_PASSPHRASE (the one used for the backup)}"
file="${1:?usage: restore-db.sh <file.dump.enc>}"
export DATABASE_URL BACKUP_PASSPHRASE

tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT
# Decrypt first: a wrong passphrase must fail before anything touches the database.
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass env:BACKUP_PASSPHRASE -in "$file" -out "$tmp"

# shellcheck disable=SC2086
docker run --rm -i ${DOCKER_NETWORK_ARGS:-} -e DATABASE_URL postgres:18 sh -c \
  'pg_restore --no-owner --no-privileges --exit-on-error --dbname="$DATABASE_URL"' < "$tmp"
echo "Restored $file"
