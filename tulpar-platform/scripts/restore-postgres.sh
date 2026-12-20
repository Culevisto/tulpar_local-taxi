#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <path-to-tulpar-dump-file>" >&2
  exit 1
fi

BACKUP_FILE="$1"
if [[ ! -f "$BACKUP_FILE" ]]; then
  echo "Backup file not found: $BACKUP_FILE" >&2
  exit 1
fi

POSTGRES_HOST="${POSTGRES_HOST:-localhost}"
POSTGRES_PORT="${POSTGRES_PORT:-5432}"
POSTGRES_DB="${POSTGRES_DB:-tulpardb}"
POSTGRES_USER="${POSTGRES_USER:-tulpar}"
POSTGRES_CONTAINER="${POSTGRES_CONTAINER:-tulpar-postgis}"
if [[ -n "${POSTGRES_PASSWORD:-}" && -z "${PGPASSWORD:-}" ]]; then
  export PGPASSWORD="$POSTGRES_PASSWORD"
fi

echo "Validating and restoring ${BACKUP_FILE} into ${POSTGRES_DB} on ${POSTGRES_HOST}:${POSTGRES_PORT}..."
if [[ "$POSTGRES_HOST" == "localhost" || "$POSTGRES_HOST" == "127.0.0.1" ]] \
   && command -v docker >/dev/null 2>&1 \
   && docker ps --format '{{.Names}}' | grep -qx "$POSTGRES_CONTAINER"; then
  docker exec -i "$POSTGRES_CONTAINER" pg_restore -l >/dev/null < "$BACKUP_FILE"
  if [[ -n "${PGPASSWORD:-}" ]]; then
    docker exec -i -e "PGPASSWORD=$PGPASSWORD" "$POSTGRES_CONTAINER" \
      pg_restore --clean --if-exists --no-owner --single-transaction --exit-on-error \
      -U "$POSTGRES_USER" -d "$POSTGRES_DB" < "$BACKUP_FILE"
  else
    docker exec -i "$POSTGRES_CONTAINER" \
      pg_restore --clean --if-exists --no-owner --single-transaction --exit-on-error \
      -U "$POSTGRES_USER" -d "$POSTGRES_DB" < "$BACKUP_FILE"
  fi
else
  pg_restore -l "$BACKUP_FILE" >/dev/null
  pg_restore \
    --clean \
    --if-exists \
    --no-owner \
    --single-transaction \
    --exit-on-error \
    -h "$POSTGRES_HOST" \
    -p "$POSTGRES_PORT" \
    -U "$POSTGRES_USER" \
    -d "$POSTGRES_DB" \
    "$BACKUP_FILE"
fi

echo "Restore completed successfully."
