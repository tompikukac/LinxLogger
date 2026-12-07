#!/usr/bin/env bash
# LinxLogger InfluxDB backup (M12a): full `influx backup` (all buckets + metadata) via the CLI
# inside the InfluxDB container, copied to ./backups/<timestamp>/ (git-ignored).
# Restore (fresh InfluxDB, same or new): see README.md › Backup and restore.
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
: "${INFLUX_CONTAINER:?set INFLUX_CONTAINER in .env}"
stamp="$(date +%Y%m%d-%H%M%S)"
dest="${BACKUP_DIR:-./backups}/$stamp"
mkdir -p "$dest"
docker exec "$INFLUX_CONTAINER" rm -rf /tmp/linxlogger-backup
# Token passed through the environment (not on the command line).
export INFLUX_TOKEN="$INFLUX_ADMIN_TOKEN"
docker exec -e INFLUX_TOKEN "$INFLUX_CONTAINER" influx backup /tmp/linxlogger-backup --host http://localhost:8086 >/dev/null
docker cp "$INFLUX_CONTAINER:/tmp/linxlogger-backup/." "$dest/"
docker exec "$INFLUX_CONTAINER" rm -rf /tmp/linxlogger-backup
chmod -R go-rwx "$dest"
echo "Backup written to $dest ($(du -sh "$dest" | cut -f1))"
