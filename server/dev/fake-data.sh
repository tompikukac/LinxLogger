#!/usr/bin/env bash
# Dummy glucose readings for the LOCAL test stack only — refuses to run anywhere else (e.g. on the NAS).
#   server/dev/fake-data.sh                 14 days of history for user "dummy", then one reading per minute (Ctrl-C stops)
#   server/dev/fake-data.sh --days 90       more history (AGP 90 d, GMI)
#   server/dev/fake-data.sh --no-live       history only
#   server/dev/fake-data.sh --delete        remove all "dummy" readings (asks for the admin token if .env has none)
#   --user NAME, --seed N          another name / other values (same seed = same values; re-running never duplicates)
# Writes with the first user's write token from .env (tokens are per bucket, the user is only a tag). Never prints a token.
set -euo pipefail
cd "$(dirname "$0")"
# Lives in server/dev/, NOT in server/influx/: the NAS checks out only server/influx (sparse), so this script never
# reaches it. It reads the notebook's server/influx/.env.
set -a; . ../influx/.env; set +a
# Only the notebook's test stack: its InfluxDB is the compose container "linxlogger-influxdb" and Grafana is in file
# mode. "localhost" alone is NOT enough — on the NAS InfluxDB is localhost too.
if [ "${GRAFANA_MODE:-files}" = api ] || [ "${INFLUX_CONTAINER:-}" != linxlogger-influxdb ] \
   || [ "$(docker ps --filter name=^linxlogger-influxdb$ --format '{{.Names}}' 2>/dev/null)" != linxlogger-influxdb ]; then
  echo "  ✗ not the local test stack (needs INFLUX_CONTAINER=linxlogger-influxdb running here, GRAFANA_MODE=files) — refusing"
  exit 1
fi
export FAKE_DATA_LOCAL_STACK=1
first_user="${USERS%% *}"
write_var="WRITE_TOKEN_$first_user"
FAKE_WRITE_TOKEN="${!write_var:-}"
[ -n "$FAKE_WRITE_TOKEN" ] || { echo "  ✗ $write_var is empty in .env — run ./setup.sh first"; exit 1; }
FAKE_ADMIN_TOKEN="${INFLUX_ADMIN_TOKEN:-}"
for arg in "$@"; do
  if [ "$arg" = "--delete" ] && [ -z "$FAKE_ADMIN_TOKEN" ]; then
    read -r -s -p "  InfluxDB all-access token (hidden, for the delete): " FAKE_ADMIN_TOKEN </dev/tty; echo
  fi
done
export FAKE_WRITE_TOKEN FAKE_ADMIN_TOKEN
exec python3 fake_data.py "$@"
