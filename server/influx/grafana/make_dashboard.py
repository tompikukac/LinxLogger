#!/usr/bin/env python3
"""Builds grafana/dashboards/linxlogger.json (Grafana 10.0.3, Flux). Edit here, then:
    python3 grafana/make_dashboard.py grafana/dashboards/linxlogger.json && ./setup.sh --no-test
Colours and bands follow the app (CLAUDE.md): range colours on the displayed 1-decimal mmol/L value,
consensus TIR bands, GMI = 3.31 + 0.02392 × mean mg/dL, CV = SD ÷ mean (population SD)."""
import json, sys
DS = {"type": "influxdb", "uid": "linxlogger-influxdb"}
BASE = '''from(bucket: "${bucket}")
  |> range(start: v.timeRangeStart, stop: v.timeRangeStop)
  |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "%s")'''
TZ = 'import "timezone"\noption location = timezone.location(name: "${tz}")\n'
# Range colours (app's measurement card, on the displayed value = stored 1-decimal mmol)
RANGE_STEPS = [
    {"color": "#7F91B6", "value": None}, {"color": "#77A5A1", "value": 3.0}, {"color": "#669664", "value": 3.9},
    {"color": "#B5A671", "value": 7.9}, {"color": "#B57B7C", "value": 10.1}, {"color": "#E0353F", "value": 13.1}]
BANDS = [  # consensus bands (app's TIR tab), on the displayed value
    ("Very low < 3.0", "r._value < 3.0", "#7F91B6"),
    ("Low 3.0–3.8", "r._value >= 3.0 and r._value < 3.9", "#77A5A1"),
    ("In range 3.9–10.0", "r._value >= 3.9 and r._value <= 10.0", "#669664"),
    ("High 10.1–13.9", "r._value > 10.0 and r._value <= 13.9", "#B5A671"),
    ("Very high > 13.9", "r._value > 13.9", "#E0353F"),
]
def target(q, ref="A"): return {"datasource": DS, "query": q, "refId": ref}
def thr(steps): return {"mode": "absolute", "steps": steps}
def color_override(name, color):
    return {"matcher": {"id": "byName", "options": name},
            "properties": [{"id": "color", "value": {"mode": "fixed", "fixedColor": color}}]}
panels = []
pid = iter(range(1, 100))

# 1 current value
panels.append({"id": next(pid), "type": "stat", "title": "Now", "datasource": DS,
  "gridPos": {"x": 0, "y": 0, "w": 6, "h": 6},
  "targets": [target('from(bucket: "${bucket}")\n  |> range(start: -1h)\n  |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "mmol")\n  |> last()\n  |> keep(columns: ["_time", "_value"])')],
  "fieldConfig": {"defaults": {"unit": "none", "decimals": 1, "displayName": "mmol/L", "color": {"mode": "thresholds"},
      "thresholds": thr(RANGE_STEPS)}, "overrides": []},
  "options": {"colorMode": "background", "graphMode": "none", "justifyMode": "center", "textMode": "value_and_name",
      "reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False}, "orientation": "auto"},
  "description": "Latest reading of the last hour (empty = no reading for an hour). Colours as on the phone."})
# 2 age
panels.append({"id": next(pid), "type": "stat", "title": "Last reading", "datasource": DS,
  "gridPos": {"x": 6, "y": 0, "w": 4, "h": 6},
  "targets": [target('from(bucket: "${bucket}")\n  |> range(start: -30d)\n  |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "mmol")\n  |> last()\n  |> map(fn: (r) => ({_time: r._time, _value: float(v: int(v: now()) - int(v: r._time)) / 60000000000.0}))')],
  "fieldConfig": {"defaults": {"unit": "m", "decimals": 0, "displayName": "ago", "color": {"mode": "thresholds"},
      "thresholds": thr([{"color": "#669664", "value": None}, {"color": "#E3C9A0", "value": 6}, {"color": "#E2A6A6", "value": 20}])}, "overrides": []},
  "options": {"colorMode": "value", "graphMode": "none", "justifyMode": "center", "textMode": "value_and_name",
      "reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False}, "orientation": "auto"},
  "description": "Minutes since the newest reading arrived (green ≤ 5 min)."})
# 3 stats
stats_q = BASE % "sgv_mgdl" + '''
  |> toFloat()
  |> group()
  |> reduce(identity: {n: 0.0, s: 0.0, q: 0.0},
            fn: (r, accumulator) => ({n: accumulator.n + 1.0, s: accumulator.s + r._value, q: accumulator.q + r._value * r._value}))
  |> map(fn: (r) => {
      mean = r.s / r.n
      sd = math.sqrt(x: r.q / r.n - mean * mean)
      minutes = float(v: int(v: v.timeRangeStop) - int(v: v.timeRangeStart)) / 60000000000.0
      return {average: mean / 18.0182, sd: sd / 18.0182, cv: sd / mean * 100.0, gmi: 3.31 + 0.02392 * mean,
              readings: r.n, coverage: r.n / minutes * 100.0}
  })'''
def ov(name, display, unit, decimals, steps=None):
    props = [{"id": "displayName", "value": display}, {"id": "unit", "value": unit}, {"id": "decimals", "value": decimals}]
    if steps: props.append({"id": "thresholds", "value": thr(steps)})
    return {"matcher": {"id": "byName", "options": name}, "properties": props}
panels.append({"id": next(pid), "type": "stat", "title": "Selected period", "datasource": DS,
  "gridPos": {"x": 10, "y": 0, "w": 14, "h": 6},
  "targets": [target('import "math"\n' + stats_q)],
  "fieldConfig": {"defaults": {"color": {"mode": "thresholds"}, "thresholds": thr([{"color": "#D7B4C4", "value": None}])},
    "overrides": [
      ov("average", "Average mmol/L", "none", 1),
      ov("sd", "SD mmol/L", "none", 1),
      ov("cv", "CV", "percent", 1, [{"color": "#7DBF7A", "value": None}, {"color": "#E8D58C", "value": 36}, {"color": "#E89A9A", "value": 40.05}]),
      ov("gmi", "GMI (est. HbA1c)", "percent", 1, [{"color": "#7DBF7A", "value": None}, {"color": "#E8D58C", "value": 7}, {"color": "#E89A9A", "value": 8.05}]),
      ov("readings", "Readings", "short", 0),
      ov("coverage", "Recorded", "percent", 0, [{"color": "#E89A9A", "value": None}, {"color": "#7DBF7A", "value": 70}]),
    ]},
  "options": {"colorMode": "value", "graphMode": "none", "justifyMode": "center", "textMode": "value_and_name",
      "reduceOptions": {"calcs": ["lastNotNull"], "fields": "/.*/", "values": False}, "orientation": "vertical"},
  "description": "Over the dashboard's time range. Same formulas as the app: population SD, CV = SD ÷ mean, GMI % = 3.31 + 0.02392 × mean mg/dL. GMI is an estimate, meaningful from 14 days with ≥ 70 % recorded; CV target < 36 %."})
# 4 glucose time series
panels.append({"id": next(pid), "type": "timeseries", "title": "Glucose (mmol/L)", "datasource": DS,
  "gridPos": {"x": 0, "y": 6, "w": 24, "h": 10},
  "targets": [target(BASE % "mmol" + '\n  |> aggregateWindow(every: v.windowPeriod, fn: mean, createEmpty: false)\n  |> keep(columns: ["_time", "_value"])\n  |> rename(columns: {_value: "mmol/L"})')],
  "fieldConfig": {"defaults": {"unit": "none", "decimals": 1, "min": 2, "max": 20, "color": {"mode": "fixed", "fixedColor": "#D7B4C4"},
      "custom": {"drawStyle": "line", "lineWidth": 2, "fillOpacity": 0, "spanNulls": 180000, "showPoints": "never",
                 "thresholdsStyle": {"mode": "area"}},
      "thresholds": thr([{"color": "transparent", "value": None}, {"color": "rgba(169, 196, 176, 0.14)", "value": 3.9},
                         {"color": "rgba(169, 196, 176, 0.07)", "value": 7.8}, {"color": "transparent", "value": 10.0}])},
    "overrides": []},
  "options": {"legend": {"showLegend": False, "displayMode": "list", "placement": "bottom"}, "tooltip": {"mode": "single", "sort": "none"}},
  "description": "Target range shaded: 3.9–7.8 stronger, 7.8–10.0 lighter. Gaps longer than 3 minutes break the line."})
# 5 TIR bar gauge
tir_cols = ['vl', 'lo', 'ir', 'hi', 'vh']
tir_sum = ", ".join("%s: accumulator.%s + (if %s then 1.0 else 0.0)" % (k, k, c) for k, (_, c, _) in zip(tir_cols, BANDS))
tir_q = BASE % "mmol" + '''
  |> group()
  |> reduce(identity: {n: 0.0, vl: 0.0, lo: 0.0, ir: 0.0, hi: 0.0, vh: 0.0},
            fn: (r, accumulator) => ({n: accumulator.n + 1.0, %s}))
  |> map(fn: (r) => ({%s}))
  |> rename(columns: {%s})''' % (
    tir_sum,
    ", ".join("%s: r.%s * 100.0 / r.n" % (k, k) for k in tir_cols),
    ", ".join('%s: "%s"' % (k, b[0]) for k, b in zip(tir_cols, BANDS)))
panels.append({"id": next(pid), "type": "bargauge", "title": "Time in ranges (selected period)", "datasource": DS,
  "gridPos": {"x": 0, "y": 16, "w": 10, "h": 9},
  "targets": [target(tir_q)],
  "fieldConfig": {"defaults": {"unit": "percent", "decimals": 1, "min": 0, "max": 100, "color": {"mode": "fixed", "fixedColor": "#669664"},
      "thresholds": thr([{"color": "#669664", "value": None}])},
    "overrides": [color_override(n, c) for n, _, c in BANDS]},
  "options": {"orientation": "horizontal", "displayMode": "basic", "showUnfilled": True, "valueMode": "color",
      "reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False}, "minVizHeight": 10, "minVizWidth": 0},
  "description": "Consensus goals: in range > 70 %, below 3.9 < 4 %, below 3.0 < 1 %, above 10.0 < 25 %, above 13.9 < 5 %. On the displayed (1-decimal) value, like the app."})
# 6 per-day stacked TIR
# one query per band (A..E), Grafana stacks them
day_targets = []
for i, (n, c, col) in enumerate(BANDS):
    q = TZ + BASE % "mmol" + '''
  |> map(fn: (r) => ({r with _value: if %s then 100.0 else 0.0}))
  |> aggregateWindow(every: 1d, fn: mean, createEmpty: false, timeSrc: "_start")
  |> keep(columns: ["_time", "_value"])
  |> rename(columns: {_value: "%s"})''' % (c, n)
    day_targets.append(target(q, "ABCDE"[i]))
panels.append({"id": next(pid), "type": "timeseries", "title": "Time in ranges per day", "datasource": DS,
  "gridPos": {"x": 10, "y": 16, "w": 14, "h": 9},
  "targets": day_targets,
  "fieldConfig": {"defaults": {"unit": "percent", "decimals": 0, "min": 0, "max": 100,
      "custom": {"drawStyle": "bars", "barAlignment": 1, "fillOpacity": 90, "lineWidth": 0, "stacking": {"mode": "normal", "group": "A"}, "showPoints": "never"}},
    "overrides": [color_override(n, c) for n, _, c in BANDS]},
  "options": {"legend": {"showLegend": True, "displayMode": "list", "placement": "bottom"}, "tooltip": {"mode": "multi", "sort": "none"}},
  "description": "Local calendar days (time zone from the tz variable). Use a range of 7 days or more."})

dash = {
  "uid": "linxlogger", "title": "Glucose", "tags": ["linxlogger", "glucose"], "timezone": "browser",
  "schemaVersion": 38, "version": 1, "editable": False, "refresh": "1m", "graphTooltip": 1,
  "time": {"from": "now-24h", "to": "now"},
  "timepicker": {"refresh_intervals": ["1m", "5m", "15m"]},
  "templating": {"list": [
    {"name": "bucket", "type": "constant", "hide": 2, "query": "linxlogger", "label": "bucket",
     "current": {"text": "linxlogger", "value": "linxlogger"}, "options": [{"text": "linxlogger", "value": "linxlogger", "selected": True}]},
    {"name": "tz", "type": "constant", "hide": 2, "query": "Europe/Budapest",
     "current": {"text": "Europe/Budapest", "value": "Europe/Budapest"}, "options": [{"text": "Europe/Budapest", "value": "Europe/Budapest", "selected": True}]},
    {"name": "user", "type": "query", "label": "User", "datasource": DS, "refresh": 2, "sort": 1, "includeAll": False, "multi": False,
     "query": 'import "influxdata/influxdb/schema"\nschema.tagValues(bucket: "${bucket}", tag: "user", predicate: (r) => r._measurement == "glucose", start: -365d)',
     "definition": "user tag values", "current": {}, "options": []},
  ]},
  "annotations": {"list": []},
  "panels": panels,
}
json.dump(dash, open(sys.argv[1], "w"), indent=2, ensure_ascii=False)
