#!/usr/bin/env bash
set -euo pipefail

POSTGRES_HOST="${POSTGRES_HOST:-localhost}"
POSTGRES_PORT="${POSTGRES_PORT:-5432}"
POSTGRES_DB="${POSTGRES_DB:-tulpardb}"
POSTGRES_USER="${POSTGRES_USER:-tulpar}"
BACKUP_DIR="${BACKUP_DIR:-./backups}"
if [[ -n "${POSTGRES_PASSWORD:-}" && -z "${PGPASSWORD:-}" ]]; then
  export PGPASSWORD="$POSTGRES_PASSWORD"
fi

mkdir -p "$BACKUP_DIR"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OUT_FILE="${BACKUP_DIR}/tulpar_${STAMP}.dump"

echo "Creating PostGIS custom-format dump at ${OUT_FILE}..."
pg_dump \
  -Fc \
  -h "$POSTGRES_HOST" \
  -p "$POSTGRES_PORT" \
  -U "$POSTGRES_USER" \
  -d "$POSTGRES_DB" \
  -f "$OUT_FILE"

echo "Backup completed: ${OUT_FILE}"
