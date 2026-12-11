#!/usr/bin/env bash
# Dummy glucose readings for the LOCAL test stack (never the NAS: only localhost is accepted).
#   ./fake-data.sh                 14 days of history for user "dummy", then one reading per minute (Ctrl-C stops)
#   ./fake-data.sh --days 90       more history (AGP 90 d, GMI)
#   ./fake-data.sh --no-live       history only
#   ./fake-data.sh --delete        remove all "dummy" readings (asks for the admin token if .env has none)
#   --user NAME, --seed N          another name / other values (same seed = same values; re-running never duplicates)
# Writes with the first user's write token from .env (tokens are per bucket, the user is only a tag). Never prints a token.
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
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
