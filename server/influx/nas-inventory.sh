#!/usr/bin/env bash
# M12b step 0 — read-only inventory of the Synology NAS before LinxLogger touches it.
# Changes NOTHING. Never prints a token or password: secrets are typed at a hidden prompt,
# passed to curl through a config on stdin (not the command line), and API answers are
# reduced to names/ids before printing.
#
#   sudo bash nas-inventory.sh            # docker needs root on DSM
#   sudo bash nas-inventory.sh --no-api   # skip the InfluxDB/Grafana API part (no prompts)
#
# Paste the whole output back into the chat (it contains names, paths and versions only).
set -uo pipefail

NO_API=0; [ "${1:-}" = "--no-api" ] && NO_API=1
h() { printf '\n== %s ==\n' "$*"; }
have() { command -v "$1" >/dev/null 2>&1; }
DOCKER="$(command -v docker || echo /usr/local/bin/docker)"

h "System"
echo "arch: $(uname -m)"
[ -f /etc.defaults/VERSION ] && . /etc.defaults/VERSION 2>/dev/null && echo "DSM: ${productversion:-?} build ${buildnumber:-?}"
for t in bash curl jq git python3 sqlite3; do
  if have "$t"; then echo "tool $t: $(command -v "$t")"; else echo "tool $t: MISSING"; fi
done
echo "bash version: $BASH_VERSION"
echo "running as: $(id -un)"

h "Network (LAN addresses)"
if have ip; then ip -4 -o addr show | awk '$2 != "lo" {print $2, $4}'; else ifconfig 2>/dev/null | awk '/inet / && $2 != "127.0.0.1" {print $2}'; fi

h "Docker containers"
if ! "$DOCKER" ps >/dev/null 2>&1; then echo "docker not usable (run with sudo?)"; exit 1; fi
"$DOCKER" ps -a --format '{{.Names}} | {{.Image}} | {{.Status}} | {{.Ports}}'

CONTAINERS="$("$DOCKER" ps -a --format '{{.Names}} {{.Image}}' | awk 'tolower($0) ~ /influx|grafana/ {print $1}')"
for c in $CONTAINERS; do
  h "Container $c"
  "$DOCKER" inspect --format 'image: {{.Config.Image}}
restart policy: {{.HostConfig.RestartPolicy.Name}}
user: {{.Config.User}}
networks: {{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}
ports: {{range $p, $b := .HostConfig.PortBindings}}{{$p}}->{{range $b}}{{.HostPort}} {{end}}{{end}}' "$c"
  echo "env var NAMES (values hidden):"
  "$DOCKER" inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$c" | sed 's/=.*//' | grep -v '^$' | sed 's/^/  /'
  echo "mounts (host → container):"
  "$DOCKER" inspect --format '{{range .Mounts}}{{println .Source "→" .Destination}}{{end}}' "$c" | grep -v '^$' | sed 's/^/  /'
  # Version from inside the container (no secrets).
  case "$c" in
    *[Gg]rafana*) "$DOCKER" exec "$c" grafana-server -v 2>&1 | grep -i '^version' | head -1 | sed 's/^/version: /' ;;
    *) "$DOCKER" exec "$c" influxd version 2>/dev/null | head -1 | sed 's/^/version: /' ;;
  esac
done

h "Grafana provisioning + dashboard folders (host side, names only)"
for c in $CONTAINERS; do
  case "$c" in *[Gg]rafana*) ;; *) continue ;; esac
  "$DOCKER" inspect --format '{{range .Mounts}}{{println .Source "|" .Destination}}{{end}}' "$c" | grep -v '^$' |
  while IFS='|' read -r src dst; do
    src="$(echo "$src" | xargs)"; dst="$(echo "$dst" | xargs)"
    echo "[$dst] host: $src  owner: $(stat -c '%U:%G %a' "$src" 2>/dev/null)  fs: $(df -T "$src" 2>/dev/null | awk 'NR==2 {print $2}')"
    if [ -d "$src" ]; then
      find "$src" -maxdepth 3 \( -name '*.yaml' -o -name '*.yml' -o -name '*.json' \) 2>/dev/null | grep -v '/plugins/' | head -40 | sed 's/^/    /'
    fi
  done
  echo "inside the container:"
  "$DOCKER" exec "$c" sh -c 'ls -la /etc/grafana/provisioning/datasources /etc/grafana/provisioning/dashboards 2>&1' | sed 's/^/  /'
done

h "InfluxDB: hashed tokens setting (names only)"
for c in $CONTAINERS; do
  case "$c" in *[Gg]rafana*) continue ;; esac
  "$DOCKER" inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$c" | grep -i 'HASHED' | sed 's/=.*/=<set>/' || true
  "$DOCKER" exec "$c" sh -c 'grep -i hashed /etc/influxdb2/config.* 2>/dev/null' || echo "no hashed-token option in env or config file (default: off)"
done

h "Disk space"
df -h /volume1 2>/dev/null || df -h

if [ "$NO_API" = 1 ]; then echo; echo "(API part skipped)"; exit 0; fi
if ! have python3; then echo; echo "python3 missing — API part skipped (it is needed to print names only)"; exit 0; fi

h "InfluxDB API (names only)"
read -r -p "InfluxDB URL [http://localhost:8086]: " IURL; IURL="${IURL:-http://localhost:8086}"
echo "health: $(curl -s "$IURL/health")"
read -r -s -p "InfluxDB all-access/operator token (hidden, Enter to skip): " ITOK; echo
if [ -n "$ITOK" ]; then
  iget() { printf 'header = "Authorization: Token %s"\n' "$ITOK" | curl -s -K - "$IURL$1"; }
  iget /api/v2/orgs | python3 -c 'import sys,json; d=json.load(sys.stdin); [print("org:", o["name"]) for o in d.get("orgs",[])] or print("orgs: none / error:", d.get("message"))'
  iget "/api/v2/buckets?limit=100" | python3 -c 'import sys,json; d=json.load(sys.stdin); [print("bucket:", b["name"], "| retention:", [r.get("everySeconds") for r in b.get("retentionRules",[])]) for b in d.get("buckets",[])]'
  iget /api/v2/authorizations | python3 -c '
import sys, json
d = json.load(sys.stdin)
a = d.get("authorizations", [])
print("authorizations:", len(a), "| token values returned by the API:", "yes" if any(x.get("token") for x in a) else "NO (hashed tokens?)")
for x in a:
    print("  token:", x.get("description") or "(no description)", "| status:", x.get("status"), "| user:", x.get("user"))
'
  unset ITOK
fi

h "Grafana API (names only)"
read -r -p "Grafana URL [http://localhost:3000]: " GURL; GURL="${GURL:-http://localhost:3000}"
echo "health: $(curl -s "$GURL/api/health" | tr -d '\n')"
read -r -p "Grafana admin user (Enter to skip): " GUSER
if [ -n "$GUSER" ]; then
  read -r -s -p "Grafana admin password (hidden): " GPASS; echo
  gget() { printf 'user = "%s:%s"\n' "$GUSER" "$GPASS" | curl -s -K - "$GURL$1"; }
  gget /api/datasources | python3 -c 'import sys,json; d=json.load(sys.stdin); [print("datasource:", x["name"], "| uid:", x["uid"], "| type:", x["type"], "| default:", x.get("isDefault"), "| read-only (provisioned):", x.get("readOnly")) for x in d] if isinstance(d,list) else print("error:", d.get("message"))'
  gget "/api/search?type=dash-folder" | python3 -c 'import sys,json; d=json.load(sys.stdin); [print("folder:", x["title"], "| uid:", x["uid"]) for x in d] if isinstance(d,list) else print("error:", d.get("message"))'
  gget "/api/search?type=dash-db&limit=500" | python3 -c 'import sys,json; d=json.load(sys.stdin); [print("dashboard:", x["title"], "| uid:", x["uid"], "| folder:", x.get("folderTitle","General")) for x in d] if isinstance(d,list) else print("error:", d.get("message"))'
  gget /api/admin/settings | python3 -c 'import sys,json; d=json.load(sys.stdin); p=d.get("paths",{}); print("grafana paths: provisioning =", p.get("provisioning"), "| data =", p.get("data"))' 2>/dev/null
  unset GPASS
fi
echo; echo "Inventory done — nothing was changed."
