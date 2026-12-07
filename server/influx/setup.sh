#!/usr/bin/env bash
# LinxLogger server setup (M12a) — idempotent, safe to run again at any time.
# Builds the whole configuration from nothing (also the disaster-recovery path):
#   InfluxDB bucket, one write token per user, a read token for Grafana,
#   Grafana datasource + dashboard (provisioning files), then the smoke test.
# Works the same against the local test stack and the NAS: only .env differs.
# Never prints a token unless --show-tokens is given.
#
#   ./setup.sh [--show-tokens] [--no-test]
set -euo pipefail
cd "$(dirname "$0")"

SHOW_TOKENS=0; RUN_TEST=1
for arg in "$@"; do
  case "$arg" in
    --show-tokens) SHOW_TOKENS=1 ;;
    --no-test) RUN_TEST=0 ;;
    *) echo "Unknown option: $arg" >&2; exit 2 ;;
  esac
done

say()  { printf '%s\n' "$*"; }
ok()   { printf '  ✓ %s\n' "$*"; }
fail() { printf '  ✗ %s\n' "$*" >&2; exit 1; }

# ── 1. Tools and .env ─────────────────────────────────────────────────────
say "1. Checks"
for tool in curl jq awk; do command -v "$tool" >/dev/null || fail "$tool is missing"; done
[ -f .env ] || fail ".env not found — copy .env.example to .env and fill it in"
chmod 600 .env
set -a; . ./.env; set +a
for v in INFLUX_URL INFLUX_URL_FOR_GRAFANA INFLUX_ORG INFLUX_BUCKET INFLUX_ADMIN_TOKEN USERS \
         GRAFANA_URL GRAFANA_ADMIN_USER GRAFANA_ADMIN_PASSWORD GRAFANA_PROVISIONING_DIR \
         GRAFANA_DASHBOARDS_DIR GRAFANA_DASHBOARDS_PATH_IN_CONTAINER; do
  [ -n "${!v:-}" ] || fail "$v is empty in .env"
done
for u in $USERS; do
  [[ "$u" =~ ^[A-Za-z0-9_-]{1,32}$ ]] || fail "user '$u' in USERS: letters, digits, _ and - only"
done
ok ".env complete"

# Write VAR=value into .env (replace or append). Value via the environment, so tokens with
# / + = never pass through sed or the command line of another process.
set_env() {
  local name="$1" value="$2" tmp
  tmp="$(mktemp)"
  NAME="$name" VALUE="$value" awk '
    BEGIN { done = 0 }
    index($0, ENVIRON["NAME"] "=") == 1 { print ENVIRON["NAME"] "=" ENVIRON["VALUE"]; done = 1; next }
    { print }
    END { if (!done) print ENVIRON["NAME"] "=" ENVIRON["VALUE"] }
  ' .env > "$tmp"
  cat "$tmp" > .env; rm -f "$tmp"
  export "$name=$value"
}

influx() {   # influx METHOD PATH [JSON] — admin token, prints the body, fails on HTTP ≥ 300
  local method="$1" path="$2" body="${3:-}" out code
  out="$(mktemp)"
  code="$(curl -sS -o "$out" -w '%{http_code}' -X "$method" "$INFLUX_URL$path" \
    -H "Authorization: Token $INFLUX_ADMIN_TOKEN" -H 'Content-Type: application/json' \
    ${body:+--data "$body"})" || { rm -f "$out"; fail "InfluxDB not reachable at $INFLUX_URL"; }
  if [ "$code" -ge 300 ]; then
    local msg; msg="$(jq -r '.message // empty' "$out" 2>/dev/null || true)"; rm -f "$out"
    fail "InfluxDB $method $path → HTTP $code ${msg:+($msg)}"
  fi
  cat "$out"; rm -f "$out"
}

# ── 2. InfluxDB: org, bucket, tokens ──────────────────────────────────────
say "2. InfluxDB ($INFLUX_URL)"
for _ in $(seq 1 30); do
  [ "$(curl -s "$INFLUX_URL/health" | jq -r '.status // empty' 2>/dev/null)" = "pass" ] && break
  sleep 2
done
[ "$(curl -s "$INFLUX_URL/health" | jq -r '.status // empty' 2>/dev/null)" = "pass" ] || fail "InfluxDB is not healthy"
ok "healthy ($(curl -s "$INFLUX_URL/health" | jq -r .version))"

ORG_ID="$(influx GET "/api/v2/orgs?org=$(jq -rn --arg o "$INFLUX_ORG" '$o|@uri')" | jq -r '.orgs[0].id // empty')"
[ -n "$ORG_ID" ] || fail "organisation '$INFLUX_ORG' not found (check INFLUX_ORG and the admin token)"
ok "organisation $INFLUX_ORG"

BUCKET_ID="$(influx GET "/api/v2/buckets?orgID=$ORG_ID&name=$(jq -rn --arg b "$INFLUX_BUCKET" '$b|@uri')" | jq -r '.buckets[0].id // empty')"
if [ -z "$BUCKET_ID" ]; then
  BUCKET_ID="$(influx POST /api/v2/buckets "$(jq -n --arg o "$ORG_ID" --arg n "$INFLUX_BUCKET" \
    '{orgID:$o, name:$n, description:"LinxLogger glucose readings", retentionRules:[]}')" | jq -r .id)"
  ok "bucket $INFLUX_BUCKET created (kept forever)"
else
  ok "bucket $INFLUX_BUCKET exists"
fi

AUTHS="$(influx GET "/api/v2/authorizations?orgID=$ORG_ID")"

# ensure_token VAR DESCRIPTION ACTION — a bucket-scoped token, created once and kept in .env.
# Kept when .env has it and it still exists in InfluxDB; otherwise the old one (if any) is
# deleted and a new one created (the phone then needs the new token).
ensure_token() {
  local var="$1" desc="$2" action="$3" current id existing new
  current="${!var:-}"
  existing="$(jq -r --arg d "$desc" '[.authorizations[] | select(.description == $d)]' <<<"$AUTHS")"
  id="$(jq -r --arg t "$current" 'map(select(.token == $t and .status == "active")) | .[0].id // empty' <<<"$existing")"
  if [ -n "$current" ] && [ -n "$id" ]; then ok "$desc — kept"; return; fi
  # Same description but a token we don't have (or not visible): replace it.
  for old in $(jq -r '.[].id' <<<"$existing"); do influx DELETE "/api/v2/authorizations/$old" >/dev/null; done
  new="$(influx POST /api/v2/authorizations "$(jq -n --arg o "$ORG_ID" --arg b "$BUCKET_ID" --arg d "$desc" --arg a "$action" \
    '{orgID:$o, description:$d, permissions:[{action:$a, resource:{type:"buckets", id:$b, orgID:$o}}]}')" | jq -r .token)"
  [ -n "$new" ] && [ "$new" != "null" ] || fail "could not create token '$desc'"
  set_env "$var" "$new"
  ok "$desc — created (saved in .env as $var)"
}

ensure_token INFLUX_READ_TOKEN "linxlogger grafana read" read
for u in $USERS; do ensure_token "WRITE_TOKEN_$u" "linxlogger write $u" write; done

# ── 3. Grafana: datasource + dashboard ────────────────────────────────────
say "3. Grafana ($GRAFANA_URL)"
render() {   # render TEMPLATE OUT — replace __VAR__ placeholders from the environment
  awk '{
    while (match($0, /__[A-Z_]+__/)) {
      name = substr($0, RSTART + 2, RLENGTH - 4)
      $0 = substr($0, 1, RSTART - 1) ENVIRON[name] substr($0, RSTART + RLENGTH)
    }
    print
  }' "$1" > "$2"
}
mkdir -p "$GRAFANA_PROVISIONING_DIR/datasources" "$GRAFANA_PROVISIONING_DIR/dashboards" "$GRAFANA_DASHBOARDS_DIR"
render grafana/templates/datasource.yaml.tmpl "$GRAFANA_PROVISIONING_DIR/datasources/linxlogger-influxdb.yaml"
render grafana/templates/dashboards.yaml.tmpl "$GRAFANA_PROVISIONING_DIR/dashboards/linxlogger.yaml"
# Grafana runs as its own user: the files must be readable (the datasource holds only the read token).
chmod 644 "$GRAFANA_PROVISIONING_DIR/datasources/linxlogger-influxdb.yaml" "$GRAFANA_PROVISIONING_DIR/dashboards/linxlogger.yaml"
jq --arg b "$INFLUX_BUCKET" --arg tz "${TIMEZONE:-Europe/Budapest}" '
  def const($v): .query = $v | .current = {text:$v, value:$v} | .options = [{text:$v, value:$v, selected:true}];
  (.templating.list[] | select(.name == "bucket")) |= const($b)
  | (.templating.list[] | select(.name == "tz")) |= const($tz)' \
  grafana/dashboards/linxlogger.json > "$GRAFANA_DASHBOARDS_DIR/linxlogger.json"
chmod 644 "$GRAFANA_DASHBOARDS_DIR/linxlogger.json"
ok "provisioning files written"

for _ in $(seq 1 30); do
  [ "$(curl -s "$GRAFANA_URL/api/health" | jq -r '.database // empty' 2>/dev/null)" = "ok" ] && break
  sleep 2
done
[ "$(curl -s "$GRAFANA_URL/api/health" | jq -r '.database // empty' 2>/dev/null)" = "ok" ] || fail "Grafana is not healthy"
grafana_post() {
  local code
  code="$(curl -sS -o /dev/null -w '%{http_code}' -X POST -u "$GRAFANA_ADMIN_USER:$GRAFANA_ADMIN_PASSWORD" "$GRAFANA_URL$1")"
  [ "$code" = "200" ] || fail "Grafana $1 → HTTP $code (check GRAFANA_ADMIN_USER / _PASSWORD)"
}
# Reload instead of restarting the container (works the same on the NAS).
grafana_post /api/admin/provisioning/datasources/reload
grafana_post /api/admin/provisioning/dashboards/reload
code="$(curl -s -o /dev/null -w '%{http_code}' -u "$GRAFANA_ADMIN_USER:$GRAFANA_ADMIN_PASSWORD" "$GRAFANA_URL/api/datasources/uid/linxlogger-influxdb/health")"
[ "$code" = "200" ] || fail "Grafana cannot query InfluxDB with the read token (HTTP $code)"
# The dashboard provider loads files asynchronously and only logs errors — ask for the dashboard itself.
for _ in $(seq 1 15); do
  code="$(curl -s -o /dev/null -w '%{http_code}' -u "$GRAFANA_ADMIN_USER:$GRAFANA_ADMIN_PASSWORD" "$GRAFANA_URL/api/dashboards/uid/linxlogger")"
  [ "$code" = "200" ] && break
  sleep 2
done
[ "$code" = "200" ] || fail "dashboard not loaded (HTTP $code) — see the Grafana log for 'provisioning.dashboard'"
ok "datasource works, dashboard loaded"

# ── 4. Smoke test ─────────────────────────────────────────────────────────
if [ "$RUN_TEST" = 1 ]; then
  say "4. Smoke test"
  ./smoke-test.sh
fi

# ── 5. What to enter on each phone ────────────────────────────────────────
say ""
say "Phone settings (Settings › Server upload):"
say "  Server address: http://<this computer's LAN address>:8086   (NAS: http://<nas-ip>:8086)"
say "  Organisation:   $INFLUX_ORG"
say "  Bucket:         $INFLUX_BUCKET"
for u in $USERS; do
  var="WRITE_TOKEN_$u"
  if [ "$SHOW_TOKENS" = 1 ]; then say "  $u: write token ${!var}"
  else say "  $u: write token in .env as $var  (./setup.sh --show-tokens to print)"; fi
done
say "Grafana: $GRAFANA_URL → Dashboards › LinxLogger › Glucose"
