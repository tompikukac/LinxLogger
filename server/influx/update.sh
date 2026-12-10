#!/usr/bin/env bash
# Update the server side after a change in the repo: get the latest version, then update Grafana's
# datasource + dashboard. InfluxDB is not touched (bucket and tokens stay); asks only for the Grafana password.
#
#   ./update.sh
set -euo pipefail
cd "$(dirname "$0")"
echo "== git pull"
before="$(git rev-parse --short HEAD)"
git pull --ff-only
after="$(git rev-parse --short HEAD)"
if [ "$before" = "$after" ]; then echo "   already up to date ($after) — updating Grafana anyway"
else echo "   $before → $after:"; git log --oneline "$before..$after" | sed 's/^/     /'; fi
echo "== Grafana"
exec ./setup.sh --grafana-only
