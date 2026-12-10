#!/usr/bin/env bash
# M12b step 1 — safety backup of the NAS's EXISTING InfluxDB + Grafana before LinxLogger
# touches anything (the rollback point). Only reads from InfluxDB/Grafana; writes only the
# new backup folder. The token is typed at a hidden prompt and passed to the container
# through the environment (never on a command line, never printed).
#
#   sudo bash nas-safety-backup.sh
#
# Overridable: INFLUX_CONTAINER (influxdb), GRAFANA_DATA (/volume1/docker/grafana),
#              DEST_ROOT (/volume1/docker/linxlogger-safety)
set -euo pipefail

INFLUX_CONTAINER="${INFLUX_CONTAINER:-influxdb}"
GRAFANA_DATA="${GRAFANA_DATA:-/volume1/docker/grafana}"
DEST_ROOT="${DEST_ROOT:-/volume1/docker/linxlogger-safety}"
DOCKER="$(command -v docker || echo /usr/local/bin/docker)"
stamp="$(date +%Y%m%d-%H%M%S)"
dest="$DEST_ROOT/before-m12b-$stamp"

echo "== File system of the Docker data (Btrfs ⇒ a DSM snapshot is possible too) =="
mount | grep -E ' /volume1 ' || df -T /volume1 2>/dev/null || true

read -r -s -p "InfluxDB all-access/operator token (hidden): " INFLUX_TOKEN; echo
[ -n "$INFLUX_TOKEN" ] || { echo "no token — nothing done"; exit 1; }
export INFLUX_TOKEN

mkdir -p "$dest"
chmod 700 "$DEST_ROOT" "$dest"

echo "== InfluxDB: full backup (all buckets + metadata) =="
"$DOCKER" exec "$INFLUX_CONTAINER" rm -rf /tmp/pre-m12b-backup
"$DOCKER" exec -e INFLUX_TOKEN "$INFLUX_CONTAINER" influx backup /tmp/pre-m12b-backup --host http://localhost:8086 >/dev/null
"$DOCKER" cp "$INFLUX_CONTAINER:/tmp/pre-m12b-backup/." "$dest/influxdb/"
"$DOCKER" exec "$INFLUX_CONTAINER" rm -rf /tmp/pre-m12b-backup
unset INFLUX_TOKEN
echo "size: $(du -sh "$dest/influxdb" | cut -f1)"
echo "buckets in the backup:"
python3 - "$dest/influxdb" <<'PY'
import glob, json, os, sys
names = set()
for f in glob.glob(os.path.join(sys.argv[1], "*.manifest")):
    m = json.load(open(f))
    for b in m.get("buckets", []):
        names.add(b.get("bucketName"))
print("  " + ", ".join(sorted(n for n in names if n)) if names else "  (no bucket list found in the manifest)")
PY

if [ -n "$GRAFANA_DATA" ] && [ -f "$GRAFANA_DATA/grafana.db" ]; then
  echo "== Grafana: grafana.db (copied twice — equal checksums ⇒ a consistent copy) =="
  mkdir -p "$dest/grafana"
  cp "$GRAFANA_DATA/grafana.db" "$dest/grafana/grafana.db"
  cp "$GRAFANA_DATA/grafana.db" "$dest/grafana/grafana.db.2"
  a="$(sha256sum "$dest/grafana/grafana.db" | cut -d' ' -f1)"
  b="$(sha256sum "$dest/grafana/grafana.db.2" | cut -d' ' -f1)"
  if [ "$a" = "$b" ]; then echo "checksums equal ✓"; rm -f "$dest/grafana/grafana.db.2"
  else echo "✗ checksums differ (Grafana wrote meanwhile) — run the script again"; fi
  if command -v sqlite3 >/dev/null; then
    echo "dashboards in the copy: $(sqlite3 "$dest/grafana/grafana.db" 'select count(*) from dashboard where is_folder = 0')"
    echo "datasources in the copy: $(sqlite3 "$dest/grafana/grafana.db" 'select count(*) from data_source')"
  fi
else
  echo "(Grafana data folder not found at $GRAFANA_DATA — skipped)"
fi

echo
echo "Backup written to $dest ($(du -sh "$dest" | cut -f1)) — nothing else was changed."
