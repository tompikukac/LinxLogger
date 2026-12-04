#!/usr/bin/env bash
# Posts synthetic readings so there is something to look at in Nightscout.
#   ./seed.sh 1 2          user 1, last 2 days, one reading per minute
#   ./seed.sh 1 --delete   remove them again
# Readings are tagged "LinxLogger · seed" and uploaded in batches of 500, like the app.
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
N="${1:?user number}"; ARG="${2:-1}"
eval "PORT=\${USER${N}_PORT}; SECRET=\${USER${N}_API_SECRET}"
U="http://${HOST:-localhost}:$PORT"; K=$(printf %s "$SECRET" | shasum -a 1 | cut -c1-40)
TAG="LinxLogger · seed"

if [ "$ARG" = --delete ]; then
  curl -s -G -X DELETE -H "API-SECRET: $K" --data-urlencode "find[device]=$TAG" "$U/api/v1/entries"; echo; exit
fi

now=$(( $(date +%s) / 60 * 60 * 1000 )); total=$(( ARG * 1440 ))
for (( start = total; start > 0; start -= 500 )); do
  n=$(( start < 500 ? start : 500 ))
  # Smooth day curve 4–12 mmol/L (72–216 mg/dL) with a little noise.
  jq -nc --argjson now "$now" --argjson s "$start" --argjson n "$n" --arg dev "$TAG" '
    [range(0; $n) | ($s - .) as $ago | ($now - $ago * 60000) as $t
     | (144 + 60 * ((($t / 3600000) * 3.14159 / 6) | sin) + (($ago * 7919) % 11 - 5)) as $v
     | {type: "sgv", sgv: ($v | round), date: $t, dateString: ($t / 1000 | todate),
        direction: "Flat", device: $dev}]' |
  curl -s -o /dev/null -w "batch of $n: HTTP %{http_code}\n" -H "API-SECRET: $K" \
       -H 'Content-Type: application/json' --data-binary @- "$U/api/v1/entries"
done
