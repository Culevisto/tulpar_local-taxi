#!/usr/bin/env bash
set -euo pipefail

POSTGRES_HOST="${POSTGRES_HOST:-localhost}"
POSTGRES_PORT="${POSTGRES_PORT:-5432}"
POSTGRES_DB="${POSTGRES_DB:-tulpardb}"
POSTGRES_USER="${POSTGRES_USER:-tulpar}"
POSTGRES_CONTAINER="${POSTGRES_CONTAINER:-tulpar-postgis}"
BACKUP_DIR="${BACKUP_DIR:-./backups}"
if [[ -n "${POSTGRES_PASSWORD:-}" && -z "${PGPASSWORD:-}" ]]; then
  export PGPASSWORD="$POSTGRES_PASSWORD"
fi

mkdir -p "$BACKUP_DIR"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OUT_FILE="${BACKUP_DIR}/tulpar_${STAMP}.dump"
TMP_FILE="${OUT_FILE}.tmp"
trap 'rm -f "$TMP_FILE"' EXIT

echo "Creating PostGIS custom-format dump at ${OUT_FILE}..."
if [[ "$POSTGRES_HOST" == "localhost" || "$POSTGRES_HOST" == "127.0.0.1" ]] \
   && command -v docker >/dev/null 2>&1 \
   && docker ps --format '{{.Names}}' | grep -qx "$POSTGRES_CONTAINER"; then
  # Match server version (PostgreSQL 16.4) to avoid host pg_dump version skew.
  if [[ -n "${PGPASSWORD:-}" ]]; then
    docker exec -e "PGPASSWORD=$PGPASSWORD" "$POSTGRES_CONTAINER" \
      pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB" > "$TMP_FILE"
  else
    docker exec "$POSTGRES_CONTAINER" \
      pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB" > "$TMP_FILE"
  fi
else
  pg_dump \
    -Fc \
    -h "$POSTGRES_HOST" \
    -p "$POSTGRES_PORT" \
    -U "$POSTGRES_USER" \
    -d "$POSTGRES_DB" \
    -f "$TMP_FILE"
fi

test -s "$TMP_FILE"
mv "$TMP_FILE" "$OUT_FILE"
echo "Backup completed: ${OUT_FILE}"
