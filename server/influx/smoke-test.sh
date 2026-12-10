#!/usr/bin/env bash
# LinxLogger server smoke test (M12a) — the same requests the app sends, without the app.
# Writes a test reading with the first user's token, reads it back with Grafana's read token,
# checks that re-sending doesn't duplicate and that wrong tokens are refused, then deletes it.
# Never prints a token.
set -euo pipefail
cd "$(dirname "$0")"
# Keep an admin token setup.sh asked for (not stored in .env); ask if run on its own.
admin_from_env="${INFLUX_ADMIN_TOKEN:-}"
set -a; . ./.env; set +a
INFLUX_ADMIN_TOKEN="${INFLUX_ADMIN_TOKEN:-$admin_from_env}"
if [ -z "$INFLUX_ADMIN_TOKEN" ]; then
  read -r -s -p "  InfluxDB all-access token (hidden, for the clean-up): " INFLUX_ADMIN_TOKEN </dev/tty; echo
fi
# Tokens reach curl through its config on stdin, never on the command line.
auth() { local s="Authorization: Token $1"; s="${s//\\/\\\\}"; printf 'header = "%s"\n' "${s//\"/\\\"}"; }

pass=0; failed=0
check() { if [ "$2" = "$3" ]; then printf '  ✓ %s\n' "$1"; pass=$((pass + 1)); else printf '  ✗ %s (expected %s, got %s)\n' "$1" "$3" "$2"; failed=$((failed + 1)); fi; }

first_user="${USERS%% *}"
write_var="WRITE_TOKEN_$first_user"
WRITE_TOKEN="${!write_var:-}"
[ -n "$WRITE_TOKEN" ] && [ -n "${INFLUX_READ_TOKEN:-}" ] || { echo "  ✗ tokens missing — run ./setup.sh first"; exit 1; }

org_q="$(jq -rn --arg o "$INFLUX_ORG" '$o|@uri')"
bucket_q="$(jq -rn --arg b "$INFLUX_BUCKET" '$b|@uri')"
ts=$(( $(date +%s) * 1000 - 60000 ))
point="glucose,user=smoke-test sgv_mgdl=92i,mmol=5.1,direction=\"Flat\",status=0i,warning=0i $ts"

write() {   # write TOKEN → HTTP code
  auth "$1" | curl -s -K - -o /dev/null -w '%{http_code}' -X POST "$INFLUX_URL/api/v2/write?org=$org_q&bucket=$bucket_q&precision=ms" \
    -H 'Content-Type: text/plain; charset=utf-8' --data-binary "$point"
}
count() {   # number of smoke-test points (read token)
  auth "$INFLUX_READ_TOKEN" | curl -s -K - -X POST "$INFLUX_URL/api/v2/query?org=$org_q" \
    -H 'Accept: application/csv' -H 'Content-Type: application/vnd.flux' \
    --data "from(bucket: \"$INFLUX_BUCKET\") |> range(start: -1h)
      |> filter(fn: (r) => r._measurement == \"glucose\" and r.user == \"smoke-test\" and r._field == \"sgv_mgdl\")
      |> count() |> keep(columns: [\"_value\"])" | awk -F, 'NR > 1 { gsub(/\r/, "", $NF); if ($NF ~ /^[0-9]+$/) n += $NF } END { print n + 0 }'
}

check "write with $first_user's token" "$(write "$WRITE_TOKEN")" 204
check "read back with Grafana's token" "$(count)" 1
check "same reading again (no duplicate)" "$(write "$WRITE_TOKEN")" 204
check "still one point" "$(count)" 1
check "wrong token refused" "$(write "not-a-valid-token")" 401
code="$(write "$INFLUX_READ_TOKEN")"; [ "$code" = 401 ] || [ "$code" = 403 ] && code=refused
check "read token cannot write" "$code" refused

# Clean up with the admin token.
code="$(auth "$INFLUX_ADMIN_TOKEN" | curl -s -K - -o /dev/null -w '%{http_code}' -X POST "$INFLUX_URL/api/v2/delete?org=$org_q&bucket=$bucket_q" \
  -H 'Content-Type: application/json' \
  --data "$(jq -nc '{start: "1970-01-01T00:00:00Z", stop: "2100-01-01T00:00:00Z",
                     predicate: "_measurement=\"glucose\" AND \"user\"=\"smoke-test\""}')")"
check "test point deleted" "$code" 204
check "nothing left" "$(count)" 0

if [ "$failed" -eq 0 ]; then echo "  ALL PASSED ($pass)"; else echo "  FAILED: $failed of $((pass + failed))"; exit 1; fi
