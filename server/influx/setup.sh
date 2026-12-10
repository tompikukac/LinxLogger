#!/usr/bin/env bash
# LinxLogger server setup (M12a, NAS mode M12b) — idempotent, safe to run again at any time.
# Builds the whole configuration from nothing (also the disaster-recovery path):
#   InfluxDB bucket, one write token per user, a read token for Grafana,
#   Grafana datasource + folder + dashboard, then the smoke test.
# Works the same against the local test stack and the NAS: only .env differs.
#
# Grafana, two ways (GRAFANA_MODE in .env):
#   files (default, local stack) — provisioning files in GRAFANA_PROVISIONING_DIR / _DASHBOARDS_DIR,
#                                  then Grafana's provisioning reload
#   api   (NAS, M12b)            — datasource, folder and dashboard through Grafana's HTTP API:
#                                  no files, no reload (a reload would re-apply the owner's own
#                                  provisioning files too)
#
# Secrets: INFLUX_ADMIN_TOKEN and GRAFANA_ADMIN_PASSWORD may be left empty in .env — then they
# are asked for (hidden) and never written anywhere. Tokens/passwords reach curl through its
# config on stdin, never on a command line (other users could see it in the process list).
# Never prints a token unless --show-tokens is given.
#
#   ./setup.sh [--check] [--show-tokens] [--no-test] [--grafana-only]
#     --check          read-only: shows what exists and what would be created; changes nothing
#     --grafana-only   only Grafana's datasource + folder + dashboard (asks only for the Grafana password;
#                      uses the read token already in .env) — what update.sh runs after a git pull
set -euo pipefail
cd "$(dirname "$0")"

SHOW_TOKENS=0; RUN_TEST=1; CHECK=0; GRAFANA_ONLY=0
for arg in "$@"; do
  case "$arg" in
    --show-tokens) SHOW_TOKENS=1 ;;
    --no-test) RUN_TEST=0 ;;
    --check) CHECK=1 ;;
    --grafana-only) GRAFANA_ONLY=1; RUN_TEST=0 ;;
    *) echo "Unknown option: $arg" >&2; exit 2 ;;
  esac
done

say()  { printf '%s\n' "$*"; }
ok()   { printf '  ✓ %s\n' "$*"; }
info() { printf '  · %s\n' "$*"; }
fail() { printf '  ✗ %s\n' "$*" >&2; exit 1; }

# ── 1. Tools and .env ─────────────────────────────────────────────────────
say "1. Checks"; [ "$CHECK" = 1 ] && say "   (--check: read-only, nothing is changed)"
for tool in curl jq awk; do command -v "$tool" >/dev/null || fail "$tool is missing"; done
[ -f .env ] || fail ".env not found — copy .env.example to .env and fill it in"
[ "$CHECK" = 1 ] || chmod 600 .env
set -a; . ./.env; set +a
GRAFANA_MODE="${GRAFANA_MODE:-files}"
case "$GRAFANA_MODE" in files|api) ;; *) fail "GRAFANA_MODE must be 'files' or 'api'" ;; esac
required="INFLUX_URL INFLUX_URL_FOR_GRAFANA INFLUX_ORG INFLUX_BUCKET USERS GRAFANA_URL GRAFANA_ADMIN_USER"
[ "$GRAFANA_MODE" = files ] && required="$required GRAFANA_PROVISIONING_DIR GRAFANA_DASHBOARDS_DIR GRAFANA_DASHBOARDS_PATH_IN_CONTAINER"
for v in $required; do [ -n "${!v:-}" ] || fail "$v is empty in .env"; done
for u in $USERS; do
  [[ "$u" =~ ^[A-Za-z0-9_-]{1,32}$ ]] || fail "user '$u' in USERS: letters, digits, _ and - only"
done
ok ".env complete (Grafana mode: $GRAFANA_MODE)"

# Secrets not kept in .env: ask (hidden). Exported for smoke-test.sh, never written to a file.
if [ "$GRAFANA_ONLY" = 1 ]; then
  [ -n "${INFLUX_READ_TOKEN:-}" ] || fail "INFLUX_READ_TOKEN is empty in .env — run ./setup.sh once first"
elif [ -z "${INFLUX_ADMIN_TOKEN:-}" ]; then
  read -r -s -p "  InfluxDB all-access token (hidden): " INFLUX_ADMIN_TOKEN </dev/tty; echo
  [ -n "$INFLUX_ADMIN_TOKEN" ] || fail "no InfluxDB admin token"
fi
if [ -z "${GRAFANA_ADMIN_PASSWORD:-}" ]; then
  read -r -s -p "  Grafana password for $GRAFANA_ADMIN_USER (hidden): " GRAFANA_ADMIN_PASSWORD </dev/tty; echo
  [ -n "$GRAFANA_ADMIN_PASSWORD" ] || fail "no Grafana password"
fi
export INFLUX_ADMIN_TOKEN="${INFLUX_ADMIN_TOKEN:-}" GRAFANA_ADMIN_PASSWORD

# curl config lines on stdin (keeps secrets off the command line). Quotes/backslashes escaped.
cfg_quote() { local s="${1//\\/\\\\}"; printf '"%s"' "${s//\"/\\\"}"; }
influx_auth() { printf 'header = %s\n' "$(cfg_quote "Authorization: Token $INFLUX_ADMIN_TOKEN")"; }
grafana_auth() { printf 'user = %s\n' "$(cfg_quote "$GRAFANA_ADMIN_USER:$GRAFANA_ADMIN_PASSWORD")"; }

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

# HTTP helper: sets $HTTP_CODE and $BODY in the calling shell (no exit on 4xx). Call it
# directly, not inside $(…), or the code is lost with the subshell.
HTTP_CODE=0; BODY=""
http() {   # http AUTHFN BASEURL METHOD PATH [JSON]
  local authfn="$1" base="$2" method="$3" path="$4" body="${5:-}" out
  out="$(mktemp)"
  HTTP_CODE="$("$authfn" | curl -sS -K - -o "$out" -w '%{http_code}' -X "$method" "$base$path" \
    -H 'Content-Type: application/json' ${body:+--data "$body"})" || { rm -f "$out"; fail "not reachable: $base"; }
  BODY="$(cat "$out")"; rm -f "$out"
}
must() {   # fail on HTTP ≥ 300 (after http …)
  [ "$HTTP_CODE" -lt 300 ] || fail "$1 → HTTP $HTTP_CODE"
}
# Fail on HTTP ≥ 300, print the body (fine inside $(…): all in one subshell).
influx()  { http influx_auth "$INFLUX_URL" "$@"; must "InfluxDB $1 $2"; printf '%s' "$BODY"; }
grafana() { http grafana_auth "$GRAFANA_URL" "$@"; must "Grafana $1 $2"; printf '%s' "$BODY"; }

# ── 2. InfluxDB: org, bucket, tokens ──────────────────────────────────────
if [ "$GRAFANA_ONLY" = 0 ]; then
say "2. InfluxDB ($INFLUX_URL)"
for _ in $(seq 1 30); do
  [ "$(curl -s "$INFLUX_URL/health" | jq -r '.status // empty' 2>/dev/null)" = "pass" ] && break
  sleep 2
done
[ "$(curl -s "$INFLUX_URL/health" | jq -r '.status // empty' 2>/dev/null)" = "pass" ] || fail "InfluxDB is not healthy"
ok "healthy ($(curl -s "$INFLUX_URL/health" | jq -r .version))"

# A lookup by name answers 404 when nothing has that name (not an empty list).
http influx_auth "$INFLUX_URL" GET "/api/v2/orgs?org=$(jq -rn --arg o "$INFLUX_ORG" '$o|@uri')"
case "$HTTP_CODE" in 200) ORG_ID="$(jq -r '.orgs[0].id // empty' <<<"$BODY")" ;; 404) ORG_ID="" ;; *) fail "InfluxDB GET orgs → HTTP $HTTP_CODE (admin token accepted?)" ;; esac
[ -n "$ORG_ID" ] || fail "organisation '$INFLUX_ORG' not found (check INFLUX_ORG and the admin token)"
ok "organisation $INFLUX_ORG"

http influx_auth "$INFLUX_URL" GET "/api/v2/buckets?orgID=$ORG_ID&name=$(jq -rn --arg b "$INFLUX_BUCKET" '$b|@uri')"
case "$HTTP_CODE" in 200) BUCKET_ID="$(jq -r '.buckets[0].id // empty' <<<"$BODY")" ;; 404) BUCKET_ID="" ;; *) fail "InfluxDB GET buckets → HTTP $HTTP_CODE" ;; esac
if [ -n "$BUCKET_ID" ]; then ok "bucket $INFLUX_BUCKET exists"
elif [ "$CHECK" = 1 ]; then info "would create bucket $INFLUX_BUCKET (kept forever)"
else
  BUCKET_ID="$(influx POST /api/v2/buckets "$(jq -n --arg o "$ORG_ID" --arg n "$INFLUX_BUCKET" \
    '{orgID:$o, name:$n, description:"LinxLogger glucose readings", retentionRules:[]}')" | jq -r .id)"
  ok "bucket $INFLUX_BUCKET created (kept forever)"
fi

AUTHS="$(influx GET "/api/v2/authorizations?orgID=$ORG_ID")"
if [ "$(jq '[.authorizations[] | select(.token != null and .token != "")] | length' <<<"$AUTHS")" = 0 ] &&
   [ "$(jq '.authorizations | length' <<<"$AUTHS")" != 0 ]; then
  fail "InfluxDB doesn't return token values (hashed tokens?) — setup.sh couldn't recognise its tokens and would replace them on every run"
fi

# ensure_token VAR DESCRIPTION ACTION — a bucket-scoped token, created once and kept in .env.
# Kept when .env has it and it still exists in InfluxDB; otherwise the old one (if any) is
# deleted and a new one created (the phone then needs the new token).
ensure_token() {
  local var="$1" desc="$2" action="$3" current id existing new
  current="${!var:-}"
  existing="$(jq -r --arg d "$desc" '[.authorizations[] | select(.description == $d)]' <<<"$AUTHS")"
  id="$(jq -r --arg t "$current" 'map(select(.token == $t and .status == "active")) | .[0].id // empty' <<<"$existing")"
  if [ -n "$current" ] && [ -n "$id" ]; then ok "$desc — kept"; return; fi
  if [ "$CHECK" = 1 ]; then
    if [ "$(jq length <<<"$existing")" != 0 ]; then info "would replace token '$desc' (exists in InfluxDB, not in .env)"
    else info "would create token '$desc'"; fi
    return
  fi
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
fi

# ── 3. Grafana: datasource + folder + dashboard ───────────────────────────
say "3. Grafana ($GRAFANA_URL, $GRAFANA_MODE)"
DS_UID=linxlogger-influxdb
DS_NAME="LinxLogger InfluxDB"
DASH_UID=linxlogger
FOLDER_UID=linxlogger-folder     # folders and dashboards share one uid space in Grafana 10
FOLDER_TITLE=LinxLogger

for _ in $(seq 1 30); do
  [ "$(curl -s "$GRAFANA_URL/api/health" | jq -r '.database // empty' 2>/dev/null)" = "ok" ] && break
  sleep 2
done
[ "$(curl -s "$GRAFANA_URL/api/health" | jq -r '.database // empty' 2>/dev/null)" = "ok" ] || fail "Grafana is not healthy"
http grafana_auth "$GRAFANA_URL" GET /api/org
[ "$HTTP_CODE" = 200 ] || fail "Grafana login refused (HTTP $HTTP_CODE) — check GRAFANA_ADMIN_USER / the password"
ok "healthy, admin login works"

# The dashboard with the bucket / time zone constants filled in.
dashboard_json() {
  jq --arg b "$INFLUX_BUCKET" --arg tz "${TIMEZONE:-Europe/Budapest}" '
    def const($v): .query = $v | .current = {text:$v, value:$v} | .options = [{text:$v, value:$v, selected:true}];
    (.templating.list[] | select(.name == "bucket")) |= const($b)
    | (.templating.list[] | select(.name == "tz")) |= const($tz)' grafana/dashboards/linxlogger.json
}

# Clashes with the owner's own Grafana content (both modes).
http grafana_auth "$GRAFANA_URL" GET "/api/datasources/name/$(jq -rn --arg n "$DS_NAME" '$n|@uri')"; by_name="$BODY"
if [ "$HTTP_CODE" = 200 ] && [ "$(jq -r .uid <<<"$by_name")" != "$DS_UID" ]; then
  fail "a datasource named '$DS_NAME' already exists with another uid — rename it first"
fi
http grafana_auth "$GRAFANA_URL" GET "/api/dashboards/uid/$DASH_UID"; dash="$BODY"
if [ "$HTTP_CODE" = 200 ] && [ "$(jq -r '.dashboard.title' <<<"$dash")" != "Glucose" ]; then
  fail "dashboard uid '$DASH_UID' is used by another dashboard ($(jq -r '.dashboard.title' <<<"$dash"))"
fi

if [ "$GRAFANA_MODE" = api ]; then
  ds_body="$(jq -n --arg uid "$DS_UID" --arg name "$DS_NAME" --arg url "$INFLUX_URL_FOR_GRAFANA" \
    --arg org "$INFLUX_ORG" --arg b "$INFLUX_BUCKET" --arg t "${INFLUX_READ_TOKEN:-}" \
    '{uid:$uid, name:$name, type:"influxdb", access:"proxy", url:$url, isDefault:false,
      jsonData:{version:"Flux", organization:$org, defaultBucket:$b, tlsSkipVerify:false},
      secureJsonData:{token:$t}}')"
  http grafana_auth "$GRAFANA_URL" GET "/api/datasources/uid/$DS_UID"
  ds_code="$HTTP_CODE"
  if [ "$CHECK" = 1 ]; then
    [ "$ds_code" = 200 ] && info "datasource '$DS_NAME' exists — would update it" || info "would create datasource '$DS_NAME' ($INFLUX_URL_FOR_GRAFANA)"
  elif [ "$ds_code" = 200 ]; then
    grafana PUT "/api/datasources/uid/$DS_UID" "$ds_body" >/dev/null; ok "datasource '$DS_NAME' updated"
  else
    grafana POST /api/datasources "$ds_body" >/dev/null; ok "datasource '$DS_NAME' created (not default)"
  fi

  http grafana_auth "$GRAFANA_URL" GET "/api/folders/$FOLDER_UID"
  if [ "$HTTP_CODE" = 200 ]; then ok "folder $FOLDER_TITLE exists"
  elif [ "$CHECK" = 1 ]; then info "would create folder $FOLDER_TITLE"
  else grafana POST /api/folders "$(jq -n --arg u "$FOLDER_UID" --arg t "$FOLDER_TITLE" '{uid:$u, title:$t}')" >/dev/null; ok "folder $FOLDER_TITLE created"
  fi

  if [ "$CHECK" = 1 ]; then
    http grafana_auth "$GRAFANA_URL" GET "/api/dashboards/uid/$DASH_UID"
    [ "$HTTP_CODE" = 200 ] && info "dashboard Glucose exists — would update it" || info "would create dashboard Glucose in $FOLDER_TITLE"
  else
    body="$(dashboard_json | jq --arg f "$FOLDER_UID" '{dashboard: (. | .id = null), folderUid:$f, overwrite:true, message:"setup.sh"}')"
    grafana POST /api/dashboards/db "$body" >/dev/null
    ok "dashboard Glucose saved in folder $FOLDER_TITLE"
  fi
else
  if [ "$CHECK" = 1 ]; then
    info "would write provisioning files to $GRAFANA_PROVISIONING_DIR and $GRAFANA_DASHBOARDS_DIR, then reload Grafana's provisioning"
  else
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
    dashboard_json > "$GRAFANA_DASHBOARDS_DIR/linxlogger.json"
    chmod 644 "$GRAFANA_DASHBOARDS_DIR/linxlogger.json"
    ok "provisioning files written"
    # Reload instead of restarting the container.
    grafana POST /api/admin/provisioning/datasources/reload >/dev/null
    grafana POST /api/admin/provisioning/dashboards/reload >/dev/null
  fi
fi

if [ "$CHECK" = 0 ]; then
  http grafana_auth "$GRAFANA_URL" GET "/api/datasources/uid/$DS_UID/health"
  [ "$HTTP_CODE" = 200 ] || fail "Grafana cannot query InfluxDB with the read token (HTTP $HTTP_CODE)"
  # The file provider loads asynchronously and only logs errors — ask for the dashboard itself.
  for _ in $(seq 1 15); do
    http grafana_auth "$GRAFANA_URL" GET "/api/dashboards/uid/$DASH_UID"
    [ "$HTTP_CODE" = 200 ] && break
    sleep 2
  done
  [ "$HTTP_CODE" = 200 ] || fail "dashboard not loaded (HTTP $HTTP_CODE) — see the Grafana log"
  ok "datasource works, dashboard loaded"
fi

if [ "$CHECK" = 1 ]; then say ""; say "Check done — nothing was changed."; exit 0; fi
if [ "$GRAFANA_ONLY" = 1 ]; then say ""; say "Grafana updated: $GRAFANA_URL → Dashboards › ${FOLDER_TITLE:-LinxLogger} › Glucose"; exit 0; fi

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
say "Grafana: $GRAFANA_URL → Dashboards › $FOLDER_TITLE › Glucose"
