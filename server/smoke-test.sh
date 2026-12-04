#!/usr/bin/env bash
# Tests the home server on its own (no app needed), with the same requests the app sends (M10b):
# status, upload, read back, duplicate upload, wrong secret, user separation, clean-up.
#   ./smoke-test.sh                 against localhost
#   ./smoke-test.sh 192.168.1.20    against another machine (e.g. the NAS, M12)
# Needs: curl, jq, shasum. Reads users from server/.env (USERn_PORT / USERn_API_SECRET).
set -uo pipefail
cd "$(dirname "$0")"
[ -f .env ] || { echo "server/.env missing — copy .env.example"; exit 2; }
set -a; . ./.env; set +a
HOST="${1:-localhost}"

USERS=$(grep -oE '^USER[0-9]+_PORT' .env | sed -E 's/USER([0-9]+)_PORT/\1/' | sort -n)
fail=0
ok()   { printf '  \033[32m✓\033[0m %s\n' "$1"; }
bad()  { printf '  \033[31m✗\033[0m %s\n' "$1"; fail=1; }
var()  { eval "printf %s \"\${$1:-}\""; }
sha1() { printf %s "$1" | shasum -a 1 | cut -c1-40; }
url()  { printf 'http://%s:%s' "$HOST" "$(var "USER$1_PORT")"; }
key()  { sha1 "$(var "USER$1_API_SECRET")"; }
tag()  { printf 'LinxLogger · smoke-test %s' "$1"; }

count_tagged() {  # <instance n> <tag>
  curl -s -G -H "API-SECRET: $(key "$1")" --data-urlencode "find[device]=$2" \
    --data-urlencode count=1000 "$(url "$1")/api/v1/entries.json" | jq 'length' 2>/dev/null || echo "?"
}
cleanup() {
  for n in $USERS; do
    curl -s -o /dev/null -G -X DELETE -H "API-SECRET: $(key "$n")" \
      --data-urlencode "find[device]=$(tag "$n")" "$(url "$n")/api/v1/entries"
  done
}
trap cleanup EXIT

for n in $USERS; do
  echo "User $n: $(var "USER${n}_NAME") — $(url "$n")"
  K=$(key "$n"); U=$(url "$n"); TAG=$(tag "$n")

  # 1. status
  st=$(curl -s -m 10 -H "API-SECRET: $K" "$U/api/v1/status.json")
  if [ "$(jq -r .status <<<"$st" 2>/dev/null)" = ok ]; then
    ok "status: Nightscout $(jq -r .version <<<"$st"), units $(jq -r .settings.units <<<"$st"), title \"$(jq -r .settings.customTitle <<<"$st")\""
    [ "$(jq -r .settings.units <<<"$st")" = mmol ] || bad "units should be mmol"
  else
    bad "status: not reachable or not authorised (${st:0:80})"; continue
  fi
  [ "$(curl -s -o /dev/null -w '%{http_code}' "$U/api/v1/entries.json")" = 401 ] \
    && ok "reading without the secret is refused (401)" || bad "data readable without the secret"

  # 2. upload 3 entries (as the app will: JSON array, sgv in mg/dL, SHA-1 secret header)
  t0=$(( ($(date +%s) - 3600) * 1000 ))
  body=$(jq -nc --argjson t "$t0" --arg dev "$TAG" '[0,1,2] | map({
      type: "sgv", sgv: (90 + . * 7), date: ($t + . * 60000),
      dateString: (($t + . * 60000) / 1000 | todate), direction: "Flat", device: $dev })')
  post() { curl -s -o /dev/null -w '%{http_code}' -H "API-SECRET: $1" -H 'Content-Type: application/json' -d "$body" "$U/api/v1/entries"; }
  code=$(post "$K"); [[ $code == 2* ]] && ok "upload 3 readings (HTTP $code)" || bad "upload failed (HTTP $code)"

  # 3. read back
  c=$(count_tagged "$n" "$TAG"); [ "$c" = 3 ] && ok "read back: 3 readings" || bad "read back: $c readings (expected 3)"
  first=$(curl -s -G -H "API-SECRET: $K" --data-urlencode "find[device]=$TAG" --data-urlencode count=1 "$U/api/v1/entries.json")
  [ "$(jq -r '.[0].sgv' <<<"$first")" = 104 ] && [ "$(jq -r '.[0].direction' <<<"$first")" = Flat ] \
    && ok "values intact (newest sgv 104 mg/dL = 5.8 mmol/L, direction Flat)" || bad "values changed: ${first:0:120}"

  # 4. duplicates
  post "$K" >/dev/null
  c=$(count_tagged "$n" "$TAG"); [ "$c" = 3 ] && ok "same upload again: still 3 (no duplicates)" || bad "duplicates: $c readings"

  # 5. wrong secret
  code=$(post "$(sha1 wrong-secret-123)"); [ "$code" = 401 ] && ok "wrong secret refused (HTTP 401)" || bad "wrong secret gave HTTP $code"
done

# 6. separation
echo "Separation"
for n in $USERS; do for m in $USERS; do
  [ "$n" = "$m" ] && continue
  c=$(count_tagged "$m" "$(tag "$n")")
  [ "$c" = 0 ] && ok "user $n's readings are not on user $m's site" || bad "user $n's readings found on user $m's site ($c)"
done; done

# 7. clean-up
cleanup; trap - EXIT
echo "Clean-up"
for n in $USERS; do
  c=$(count_tagged "$n" "$(tag "$n")"); [ "$c" = 0 ] && ok "user $n: test readings deleted" || bad "user $n: $c test readings left"
done

[ $fail = 0 ] && echo "ALL PASSED" || { echo "FAILED"; exit 1; }
