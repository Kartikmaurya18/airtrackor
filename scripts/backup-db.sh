#!/usr/bin/env bash
# Encrypted backup of a PostgreSQL database (used for the Neon database behind the Render deployment).
#
#   DATABASE_URL='postgresql://user:password@host/db?sslmode=require' BACKUP_PASSPHRASE='long secret' \
#     bash scripts/backup-db.sh [output-directory]
#
# Writes aerotrack-<UTC time>.dump.enc: pg_dump custom format, encrypted with AES-256 (openssl, PBKDF2).
# Left out on purpose: sign-in sessions (nobody needs them back) and the position history (simulated, large,
# disposable). Accounts, saved filters, watchlists and alerts are included: this file holds personal data, keep it
# private and delete old copies. Needs Docker (for pg_dump 18) and openssl. Restore: scripts/restore-db.sh.
set -euo pipefail
: "${DATABASE_URL:?set DATABASE_URL to the database to back up}"
: "${BACKUP_PASSPHRASE:?set BACKUP_PASSPHRASE (the backup cannot be read without it)}"
out_dir="${1:-backups}"
mkdir -p "$out_dir"
file="$out_dir/aerotrack-$(date -u +%Y%m%dT%H%MZ).dump.enc"
export DATABASE_URL BACKUP_PASSPHRASE

# DOCKER_NETWORK_ARGS: only for testing against a database on this machine.
# shellcheck disable=SC2086
docker run --rm ${DOCKER_NETWORK_ARGS:-} -e DATABASE_URL postgres:18 sh -c \
  'pg_dump --format=custom --no-owner --no-privileges \
     --exclude-table-data="spring_session*" --exclude-table-data="aircraft_position*" \
     --dbname="$DATABASE_URL"' \
  | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass env:BACKUP_PASSPHRASE -out "$file.part"

mv "$file.part" "$file"
echo "Backup written: $file ($(wc -c < "$file") bytes)"
