#!/usr/bin/env bash
# Readings per user in the bucket: count, first and last reading (UTC), minutes since the last one.
# Read-only, uses Grafana's read token from .env (passed to curl on stdin, never printed).
#
#   ./count.sh            # all time
#   ./count.sh 24h        # only the last 24 hours (any Flux duration: 30m, 7d, …)
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
[ -n "${INFLUX_READ_TOKEN:-}" ] || { echo "INFLUX_READ_TOKEN is empty — run ./setup.sh first" >&2; exit 1; }
range="${1:-}"
case "$range" in "") start=0 ;; *[!0-9a-z]*) echo "bad duration: $range" >&2; exit 2 ;; *) start="-$range" ;; esac

org_q="$(jq -rn --arg o "$INFLUX_ORG" '$o|@uri')"
query="from(bucket: \"$INFLUX_BUCKET\") |> range(start: $start)
  |> filter(fn: (r) => r._measurement == \"glucose\" and r._field == \"sgv_mgdl\")
  |> group(columns: [\"user\"])
  |> reduce(identity: {n: 0, first: 4102444800, last: 0}, fn: (r, accumulator) => ({
       n: accumulator.n + 1,
       first: if uint(v: r._time) / uint(v: 1000000000) < uint(v: accumulator.first) then int(v: uint(v: r._time) / uint(v: 1000000000)) else accumulator.first,
       last:  if uint(v: r._time) / uint(v: 1000000000) > uint(v: accumulator.last)  then int(v: uint(v: r._time) / uint(v: 1000000000)) else accumulator.last }))
  |> keep(columns: [\"user\", \"n\", \"first\", \"last\"])"

printf 'header = "Authorization: Token %s"\n' "$INFLUX_READ_TOKEN" |
  curl -sS -K - -X POST "$INFLUX_URL/api/v2/query?org=$org_q" \
    -H 'Accept: application/csv' -H 'Content-Type: application/vnd.flux' --data "$query" |
  tr -d '\r' |
  awk -F, -v now="$(date +%s)" '
    NF < 2 { next }
    !hdr { for (i = 1; i <= NF; i++) col[$i] = i; hdr = 1
           if (!("user" in col)) { print "unexpected answer: " $0; exit 1 }
           printf "%-12s %8s  %-20s  %-20s  %s\n", "user", "readings", "first (UTC)", "last (UTC)", "min ago"; next }
    $col["user"] == "user" { next }
    { f = $col["first"]; l = $col["last"]; rows++
      printf "%-12s %8d  %-20s  %-20s  %d\n", $col["user"], $col["n"], fmt(f), fmt(l), (now - l) / 60 }
    function fmt(t,  c, r) { c = "date -u -d @" t " +%Y-%m-%dT%H:%M:%S 2>/dev/null || date -u -r " t " +%Y-%m-%dT%H:%M:%S"
                             c | getline r; close(c); return r }
    END { if (!rows) print "(no readings)" }'
