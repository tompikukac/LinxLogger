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
# Time-in-range bands, top to bottom (user, 2026-12-07): the phone's 24 h card split (mid 3.9–7.8 /
# mid-high 7.8–10.0) plus the consensus very high > 13.9; both lows merged. On the displayed value.
BANDS = [  # (key, label, condition, colour)
    ("vh", "Very high > 13.9", "r._value > 13.9", "#E0353F"),
    ("hi", "High 10.1–13.9", "r._value > 10.0 and r._value <= 13.9", "#B57B7C"),
    ("mh", "Mid-high 7.9–10.0", "r._value > 7.8 and r._value <= 10.0", "#B5A671"),
    ("ir", "In range 3.9–7.8", "r._value >= 3.9 and r._value <= 7.8", "#669664"),
    ("lo", "Low < 3.9", "r._value < 3.9", "#77A5A1"),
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
  "gridPos": {"x": 0, "y": 0, "w": 4, "h": 6},
  "targets": [target('from(bucket: "${bucket}")\n  |> range(start: -1h)\n  |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "mmol")\n  |> last()\n  |> keep(columns: ["_time", "_value"])')],
  "fieldConfig": {"defaults": {"unit": "none", "decimals": 1, "displayName": "mmol/L", "color": {"mode": "thresholds"},
      "thresholds": thr(RANGE_STEPS)}, "overrides": []},
  "options": {"colorMode": "background", "graphMode": "none", "justifyMode": "center", "textMode": "value_and_name",
      "reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False}, "orientation": "auto"},
  "description": "Latest reading of the last hour (empty = no reading for an hour). Colours as on the phone."})
# 1b 15-min change (same rule + colours as the phone's card and notification, GlucoseDelta / DeltaBand):
# displayed latest − displayed reading closest to 15 min earlier (13–17 min), only while the latest is ≤ 5 min old.
DELTA_Q = '''import "array"
import "math"
data = from(bucket: "${bucket}")
  |> range(start: -1h)
  |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "mmol")
  |> keep(columns: ["_time", "_value"])
latest = data |> last() |> findRecord(fn: (key) => true, idx: 0)
target = int(v: latest._time) - 900000000000
earlier = data
  |> map(fn: (r) => ({r with dist: math.abs(x: float(v: int(v: r._time) - target))}))
  |> filter(fn: (r) => r.dist <= 120000000000.0)
  |> sort(columns: ["dist"])
  |> first()
  |> findRecord(fn: (key) => true, idx: 0)
fresh = exists latest._value and int(v: now()) - int(v: latest._time) <= 300000000000
ok = fresh and exists earlier._value
array.from(rows: [{_time: now(), ok: ok, d: if ok then math.round(x: (latest._value - earlier._value) * 10.0) / 10.0 else 0.0}])
  |> filter(fn: (r) => r.ok)
  |> map(fn: (r) => ({_time: r._time, _value: r.d}))'''
# Bands on the displayed change (falling turns colour sooner; the boundary belongs to the calmer band):
# very fast < −1.5 · fast −1.5…−1.1 · changing −1.0…−0.6 · stable −0.5…+0.5 · changing +0.6…+1.5 · fast +1.6…+2.5 · very fast > +2.5
CHANGE_STEPS = [
    {"color": "#F0646C", "value": None}, {"color": "#FF8A5C", "value": -1.55}, {"color": "#E8D58C", "value": -1.05},
    {"color": "#7DBF7A", "value": -0.55}, {"color": "#E8D58C", "value": 0.55}, {"color": "#FF8A5C", "value": 1.55},
    {"color": "#F0646C", "value": 2.55}]
panels.append({"id": next(pid), "type": "gauge", "title": "15 min change", "datasource": DS,
  "gridPos": {"x": 4, "y": 0, "w": 4, "h": 6},
  "targets": [target(DELTA_Q)],
  "fieldConfig": {"defaults": {"unit": "none", "decimals": 1, "min": -2, "max": 3, "displayName": "mmol/L",
      "color": {"mode": "thresholds"}, "thresholds": thr(CHANGE_STEPS), "noValue": "–"}, "overrides": []},
  "options": {"showThresholdMarkers": True, "showThresholdLabels": False, "orientation": "auto",
      "reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False}, "text": {}},
  "description": "Like the phone: latest value − value 15 min earlier (13–17 min), only while the latest reading is at most 5 min old. Scale −2 … +3 as the phone's bar; colour = how fast: green stable (±0.5), yellow changing, orange fast, red very fast. Falling turns colour sooner than rising."})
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
              readings: r.n, coverage: r.n / minutes * 100.0, days: minutes / 1440.0}
  })'''
STATS_HEAD = 'import "math"\nimport "strings"\nimport "internal/debug"\none = (x) => {\n  s = string(v: math.round(x: x * 10.0) / 10.0)\n  return if strings.containsStr(v: s, substr: ".") then s else s + ".0"\n}\n'
def ov(name, display, unit, decimals, steps=None):
    props = [{"id": "displayName", "value": display}, {"id": "unit", "value": unit}, {"id": "decimals", "value": decimals}]
    if steps: props.append({"id": "thresholds", "value": thr(steps)})
    return {"matcher": {"id": "byName", "options": name}, "properties": props}
# 3 Period gauges (option B, user 2026-12-07): Average · SD · CV · GMI, the same gauge type as the 15 min change.
# A string column moved into the group key becomes a Grafana label ⇒ usable in displayName (second line).
def gauge_panel(title, x, query, lo, hi, steps, unit, decimals, display, desc, no_value="–"):
    return {"id": next(pid), "type": "gauge", "title": title, "datasource": DS,
      "gridPos": {"x": x, "y": 0, "w": 4, "h": 6},
      "targets": [target(STATS_HEAD + query)],
      "fieldConfig": {"defaults": {"unit": unit, "decimals": decimals, "min": lo, "max": hi, "displayName": display,
          "color": {"mode": "thresholds"}, "thresholds": thr(steps), "noValue": no_value}, "overrides": []},
      "options": {"showThresholdMarkers": True, "showThresholdLabels": False, "orientation": "auto",
          "reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False}, "text": {}},
      "description": desc}
GREY = "#5A5560"
panels.append(gauge_panel("Average", 8, stats_q + '''
  |> map(fn: (r) => ({_value: r.average}))''', 3, 10,
  [{"color": GREY, "value": None}, {"color": "#669664", "value": 5.0}, {"color": "#B5A671", "value": 5.85}, {"color": GREY, "value": 8.65}],
  "none", 1, "mmol/L",
  "**Average glucose** over the dashboard's time range, on the phone's 3–10 mmol/L scale (Glucose tab › averages).\n\n"
  "🟩 **5.0–5.8** typical without diabetes · 🟨 **up to 8.6** target with diabetes (an average of 8.6 ≈ GMI 7 %).\n\n"
  "Severe sensor-fault readings are never uploaded, so they don't count."))
panels.append(gauge_panel("SD", 12, stats_q + '''
  |> map(fn: (r) => ({_value: r.sd, spread: one(x: r.average - r.sd) + "–" + one(x: r.average + r.sd) + " mmol/L"}))
  |> group(columns: ["spread"])''', 0, 4,
  # Rule of thumb (no consensus target for SD, user asked for colours 2026-12-07): green < 2.0 · yellow 2.0–3.0 · red > 3.0.
  [{"color": "#7DBF7A", "value": None}, {"color": "#E8D58C", "value": 1.95}, {"color": "#E89A9A", "value": 3.05}],
  "none", 1, "${__field.labels.spread}",
  "**SD — standard deviation (mmol/L).** The typical distance of a reading from the average: most readings lie within "
  "average ± SD — the range shown under the number. Lower = steadier.\n\nIt grows with the average, so to compare periods or people use **CV**. Without diabetes "
  "usually 0.5–1.0; with diabetes 2–3 is common.\n\n🟩 **< 2.0** steady · 🟨 **2.0–3.0** moderate swings · 🟥 **> 3.0** large swings. "
  "These colours are a rule of thumb — unlike CV there is no agreed SD target.\n\n"
  "Population SD over every reading in the time range — same as the phone's Stats › Variability."))
panels.append(gauge_panel("CV", 16, stats_q + '''
  |> map(fn: (r) => ({_value: r.cv}))''', 0, 60,
  [{"color": "#7DBF7A", "value": None}, {"color": "#E8D58C", "value": 36}, {"color": "#E89A9A", "value": 40.05}],
  "percent", 0, "target < 36 %",
  "**CV — coefficient of variation.** SD ÷ average × 100: how much glucose swings *relative to its level*, so it can be "
  "compared between periods and people.\n\n🟩 **< 36 %** stable (international target) · 🟨 **36–40 %** borderline · "
  "🟥 **> 40 %** large swings — lows become more likely.\n\nSame as the phone's Stats › Variability."))
panels.append(gauge_panel("GMI (est. HbA1c)", 20, stats_q + '''
  |> map(fn: (r) => {
      ok = r.days >= 13.99 and r.coverage >= 70.0
      return {_value: if ok then r.gmi else debug.null(type: "float"),
              note: if ok then string(v: int(v: math.round(x: 12.71 + 4.70587 * r.average))) + " mmol/mol · estimate"
                    else if r.days < 13.99 then "needs ≥ 14 days" else "needs 70 % recorded"}
  })
  |> group(columns: ["note"])''', 5, 10,
  [{"color": "#7DBF7A", "value": None}, {"color": "#E8D58C", "value": 7}, {"color": "#E89A9A", "value": 8.05}],
  "percent", 1, "${__field.labels.note}",
  "**GMI — Glucose Management Indicator.** An **estimate** of lab HbA1c from the average glucose: "
  "GMI % = 3.31 + 0.02392 × average mg/dL (mmol/mol = 12.71 + 4.70587 × average mmol/L).\n\n"
  "🟩 **< 7 %** · 🟨 **7–8 %** · 🟥 **> 8 %**\n\nShown only for a time range of **≥ 14 days with ≥ 70 % recorded** "
  "(see Status) — shorter ranges show \"–\". Not a lab result: it can differ from HbA1c by 0.5 % or more. "
  "Same as the phone's Stats › GMI."))
# 4 glucose time series — line coloured by range like the phone's chart (Line* colours, thresholds = the displayed-value
# bands 2.95 / 3.85 / 7.85 / 10.05 / 13.05 as ChartMath.rangeRuns; gradientMode "scheme" colours the line by value).
# The thresholds now colour the line, so the target shading comes from query B: flat helper series at 3.9 / 7.8 / 10.0
# filled between each other (fillBelowTo), hidden from tooltip and legend.
BAND_Q = '''import "array"
array.from(rows: [{_time: v.timeRangeStart, b39: 3.9, b78: 7.8, b100: 10.0},
                  {_time: v.timeRangeStop, b39: 3.9, b78: 7.8, b100: 10.0}])'''
def helper(name, props):
    return {"matcher": {"id": "byName", "options": name}, "properties": [
        {"id": "custom.lineWidth", "value": 0}, {"id": "custom.hideFrom", "value": {"tooltip": True, "legend": True, "viz": False}},
        {"id": "color", "value": {"mode": "fixed", "fixedColor": "#A9C4B0"}}, {"id": "custom.gradientMode", "value": "none"},
        {"id": "custom.thresholdsStyle", "value": {"mode": "off"}}] + props}
GRAPH_AXIS_W = 54
GLUCOSE_ID = next(pid)
panels.append({"id": GLUCOSE_ID, "type": "timeseries", "title": "Glucose (mmol/L)", "datasource": DS,
  "gridPos": {"x": 0, "y": 6, "w": 24, "h": 10},
  "targets": [target(BASE % "mmol" + '\n  |> aggregateWindow(every: v.windowPeriod, fn: mean, createEmpty: true)\n  |> keep(columns: ["_time", "_value"])\n  |> rename(columns: {_value: "mmol/L"})'),
              target(BAND_Q, "B")],
  "fieldConfig": {"defaults": {"unit": "none", "decimals": 1, "color": {"mode": "thresholds"},
      # Axis follows the data but always shows at least 3–12 (like the phone's chart), so the target band is visible.
      # axisWidth: the y axis as wide as the notes strip's label column below, so both time axes line up.
      "custom": {"axisWidth": GRAPH_AXIS_W, "axisSoftMin": 3, "axisSoftMax": 12, "drawStyle": "line", "lineWidth": 2, "fillOpacity": 0, "spanNulls": 180000,
                 "showPoints": "never", "gradientMode": "scheme", "thresholdsStyle": {"mode": "off"}},
      "thresholds": thr([{"color": "#9EB8E8", "value": None}, {"color": "#94D3CC", "value": 2.95}, {"color": "#7DBF7A", "value": 3.85},
                         {"color": "#E8D58C", "value": 7.85}, {"color": "#E89A9A", "value": 10.05}, {"color": "#FF4D55", "value": 13.05}])},
    "overrides": [
      helper("b39", [{"id": "custom.fillOpacity", "value": 0}]),
      helper("b78", [{"id": "custom.fillBelowTo", "value": "b39"}, {"id": "custom.fillOpacity", "value": 14}]),
      helper("b100", [{"id": "custom.fillBelowTo", "value": "b78"}, {"id": "custom.fillOpacity", "value": 7}]),
    ]},
  "options": {"legend": {"showLegend": False, "displayMode": "list", "placement": "bottom"}, "tooltip": {"mode": "single", "sort": "none"}},
  "description": "Coloured by range like the phone's chart: blue < 3.0 · turquoise 3.0–3.8 · green 3.9–7.8 · yellow 7.9–10.0 · "
    "red 10.1–13.0 · bright red > 13.0. The axis follows the readings (always at least 3–12). Target range shaded: "
    "3.9–7.8 stronger, 7.8–10.0 lighter. Gaps longer than 3 minutes break the line."})
# 5 TIR bar gauge
tir_q = BASE % "mmol" + '''
  |> group()
  |> reduce(identity: {n: 0.0, %s},
            fn: (r, accumulator) => ({n: accumulator.n + 1.0, %s}))
  |> map(fn: (r) => ({%s}))
  |> rename(columns: {%s})''' % (
    ", ".join("%s: 0.0" % k for k, _, _, _ in BANDS),
    ", ".join("%s: accumulator.%s + (if %s then 1.0 else 0.0)" % (k, k, c) for k, _, c, _ in BANDS),
    ", ".join("%s: r.%s * 100.0 / r.n" % (k, k) for k, _, _, _ in BANDS),
    ", ".join('%s: "%s"' % (k, n) for k, n, _, _ in BANDS))
# Time in ranges (user 2026-12-07): donut without legend on the left, the table (below) right next to it.
TIR_DESC = ("**Time in ranges** over the dashboard's time range. Bands top to bottom: very high > 13.9 · high 10.1–13.9 · "
  "mid-high 7.9–10.0 · in range 3.9–7.8 · low < 3.9 — the phone's 24 h card bands plus very high. On the displayed "
  "(1-decimal) value, like the app.\n\nConsensus goals: **3.9–10.0 > 70 %** (in range + mid-high), below 3.9 < 4 %, "
  "above 10.0 < 25 %, above 13.9 < 5 %.")
panels.append({"id": next(pid), "type": "piechart", "title": "Time in ranges (selected period)", "datasource": DS,
  "gridPos": {"x": 0, "y": 16, "w": 7, "h": 9},
  "targets": [target(tir_q)],
  # Flux doesn't keep column order — fix it here (top to bottom as in BANDS).
  "transformations": [{"id": "organize", "options": {"indexByName": {n: i for i, (_, n, _, _) in enumerate(BANDS)}}}],
  "fieldConfig": {"defaults": {"unit": "percent", "decimals": 1, "color": {"mode": "fixed", "fixedColor": "#669664"}},
    "overrides": [color_override(n, col) for _, n, _, col in BANDS]},
  # No legend (user 2026-12-07): the table next to it has the values, colours and goals.
  "options": {"pieType": "donut", "displayLabels": [],
      "legend": {"showLegend": False, "displayMode": "list", "placement": "right", "values": []},
      "tooltip": {"mode": "single", "sort": "none"},
      "reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False}},
  "description": TIR_DESC})
# 6 Time in ranges per day (user 2026-12-10, like the phone's Stats › TIR › Per day): the last 14 local days incl.
# today, one stacked bar each in the five BANDS, % in 3.9–10.0 in the day label. Today and days with < 70 % of their
# minutes recorded are a second, faded set of fields (the bar chart colours per field, not per bar). Days without a
# reading come from a zero row each, so they keep their slot. Fixed 14 days, not the time picker.
DAY_ROWS = ",\n  ".join('{day: date.sub(d: %dd, from: today), b: "ir", n: 0}' % k for k in range(13, -1, -1))
DAY_KEYS = ["lo", "ir", "mh", "hi", "vh"]   # bottom to top
PER_DAY_Q = """import "array"
import "date"
import "internal/debug"
import "math"
import "timezone"
option location = timezone.location(name: "${tz}")
today = date.truncate(t: now(), unit: 1d)
zeros = array.from(rows: [
  """ + DAY_ROWS + """])
counts = from(bucket: "${bucket}")
  |> range(start: date.sub(d: 13d, from: today))
  |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "mmol")
  |> map(fn: (r) => ({day: date.truncate(t: r._time, unit: 1d), n: 1,
       b: if r._value > 13.9 then "vh" else if r._value > 10.0 then "hi" else if r._value > 7.8 then "mh" else if r._value >= 3.9 then "ir" else "lo"}))
union(tables: [counts, zeros])
  |> group(columns: ["day", "b"])
  |> sum(column: "n")
  |> group()
  |> pivot(rowKey: ["day"], columnKey: ["b"], valueColumn: "n")
  |> sort(columns: ["day"])
  |> map(fn: (r) => {
""" + "".join("       %s = if exists r.%s then float(v: r.%s) else 0.0\n" % (k, k, k) for k in DAY_KEYS) + """       n = lo + ir + mh + hi + vh
       minutes = float(v: int(v: date.add(d: 1d, to: r.day)) - int(v: r.day)) / 60000000000.0   // 23/25 h on DST days
       faded = r.day == today or n < 0.7 * minutes
       k = if n > 0.0 then 100.0 / n else 0.0
       mo = date.month(t: r.day)
       dd = date.monthDay(t: r.day)
       md = (if mo < 10 then "0" else "") + string(v: mo) + "-" + (if dd < 10 then "0" else "") + string(v: dd)
       pct = if n > 0.0 then string(v: int(v: math.round(x: (ir + mh) * k))) + " %" else "–"
       nul = debug.null(type: "float")
       return {label: md + " · " + pct,
""" + ",\n".join("         %s: if faded then nul else %s * k, %s_f: if faded then %s * k else nul" % (k, k, k, k) for k in DAY_KEYS) + """}
     })"""
BAND_BY_KEY = {k: (n, col) for k, n, _, col in BANDS}
def day_field(name, display, colour, opacity=100):
    # The bar chart applies fillOpacity over the colour's own alpha, so fading is done with fillOpacity.
    return {"matcher": {"id": "byName", "options": name}, "properties": [
        {"id": "displayName", "value": display}, {"id": "color", "value": {"mode": "fixed", "fixedColor": colour}},
        {"id": "custom.fillOpacity", "value": opacity}]}
panels.append({"id": next(pid), "type": "barchart", "title": "Time in ranges per day (last 14 days)", "datasource": DS,
  "gridPos": {"x": 0, "y": 33, "w": 24, "h": 9},
  "targets": [target(PER_DAY_Q)],
  "transformations": [{"id": "organize", "options": {"indexByName": dict(
      [("label", 0)] + [(k, 1 + i) for i, k in enumerate(DAY_KEYS)] + [(k + "_f", 6 + i) for i, k in enumerate(DAY_KEYS)])}}],
  "fieldConfig": {"defaults": {"unit": "percent", "decimals": 0, "min": 0, "max": 100,
      "custom": {"fillOpacity": 100, "lineWidth": 0, "gradientMode": "none", "axisPlacement": "left", "axisLabel": "",
                 "axisGridShow": True, "hideFrom": {"legend": False, "tooltip": False, "viz": False}}},
    "overrides": [day_field(k, BAND_BY_KEY[k][0], BAND_BY_KEY[k][1]) for k in DAY_KEYS]
               + [day_field(k + "_f", BAND_BY_KEY[k][0], BAND_BY_KEY[k][1], 40) for k in DAY_KEYS]},
  "options": {"xField": "label", "orientation": "vertical", "stacking": "normal", "showValue": "never",
      "barWidth": 0.8, "groupWidth": 0.7, "barRadius": 0, "fullHighlight": False, "xTickLabelRotation": 0,
      "xTickLabelSpacing": 0, "legend": {"showLegend": False, "displayMode": "list", "placement": "bottom", "calcs": []},
      "tooltip": {"mode": "multi", "sort": "none"}},
  "description": "**Time in ranges per day** for the last 14 days (fixed, not the time picker), like the phone's "
    "Stats › TIR › Per day. Each bar is one local day, bottom to top: low < 3.9 · in range 3.9–7.8 · mid-high 7.9–10.0 · "
    "high 10.1–13.9 · very high > 13.9 (on the displayed value).\n\nUnder each bar: the date and the share in "
    "**3.9–10.0** that day (goal > 70 %). **Faded** = today (still running) or a day with less than 70 % of its "
    "readings. A day without readings stays empty."})

# 7 AGP (user 2026-12-07, replaces "time in ranges per day"): same method as the phone's Stats › AGP (Agp.kt):
# local 15-min slots, 5/25/50/75/95th percentiles, a slot needs ≥ 5 readings, circular ±2-slot (±30 min) mean.
# Its own period (variable agp: 14/30/90 days, like the phone) — the slots are drawn on yesterday's date and the panel
# shows yesterday 00:00–24:00 (relative time now/d + shift 1d/d; "now/d" alone = today *so far*), whatever the range is.
AGP_Q = '''import "date"
import "timezone"
option location = timezone.location(name: "${tz}")
day0 = date.sub(d: 1d, from: date.truncate(t: now(), unit: 1d))   // yesterday 00:00 local
data = from(bucket: "${bucket}")
  |> range(start: -${agp}d)
  |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "mmol")
  |> map(fn: (r) => ({_value: r._value, slot: (date.hour(t: r._time) * 60 + date.minute(t: r._time)) / 15}))
  |> group(columns: ["slot"])
pct = (q, name) => data
  |> quantile(q: q, method: "exact_mean")
  |> map(fn: (r) => ({slot: r.slot, _value: r._value, p: name}))
counts = data |> count() |> filter(fn: (r) => r._value >= 5) |> keep(columns: ["slot"])
all = union(tables: [pct(q: 0.05, name: "5 %"), pct(q: 0.25, name: "25 %"), pct(q: 0.5, name: "Median"),
                     pct(q: 0.75, name: "75 %"), pct(q: 0.95, name: "95 %")])
  |> group()
raw = join(tables: {a: all, c: counts |> group()}, on: ["slot"])
shift = (k) => raw |> map(fn: (r) => ({r with slot: (r.slot + k + 96) % 96}))
union(tables: [shift(k: -2), shift(k: -1), shift(k: 0), shift(k: 1), shift(k: 2)])
  |> group(columns: ["p", "slot"])
  |> mean()
  |> group(columns: ["p"])
  |> map(fn: (r) => ({_time: date.add(d: duration(v: int(v: r.slot) * 15 * 60 * 1000000000), to: day0), _value: r._value, p: r.p}))
  |> sort(columns: ["_time"])'''
def series_override(name, props):
    return {"matcher": {"id": "byFrameRefID" if False else "byName", "options": name}, "properties": props}
AGP_BAND = "#6F8BC4"
panels.append({"id": next(pid), "type": "timeseries", "title": "AGP — typical day (last ${agp} days)", "datasource": DS,
  "gridPos": {"x": 0, "y": 42, "w": 24, "h": 10},
  "timeFrom": "now/d", "timeShift": "1d/d", "hideTimeOverride": True,
  "targets": [target(AGP_Q)],
  "transformations": [{"id": "renameByRegex", "options": {"regex": "^_value (.*)$", "renamePattern": "$1"}}],
  "fieldConfig": {"defaults": {"unit": "none", "decimals": 1, "min": 2,
      "custom": {"axisSoftMax": 12, "drawStyle": "line", "lineWidth": 0, "fillOpacity": 0, "showPoints": "never",
                 "lineInterpolation": "smooth", "spanNulls": False, "thresholdsStyle": {"mode": "dashed"}},
      "color": {"mode": "fixed", "fixedColor": AGP_BAND},
      "thresholds": thr([{"color": "transparent", "value": None}, {"color": "#7F91B6", "value": 3.0},
                         {"color": "#669664", "value": 3.9}, {"color": "#B5A671", "value": 10.0}])},
    "overrides": [
      series_override("95 %", [{"id": "custom.fillBelowTo", "value": "5 %"}, {"id": "custom.fillOpacity", "value": 22},
                               {"id": "color", "value": {"mode": "fixed", "fixedColor": AGP_BAND}}]),
      series_override("75 %", [{"id": "custom.fillBelowTo", "value": "25 %"}, {"id": "custom.fillOpacity", "value": 55},
                               {"id": "color", "value": {"mode": "fixed", "fixedColor": AGP_BAND}}]),
      series_override("Median", [{"id": "custom.lineWidth", "value": 3},
                                 {"id": "color", "value": {"mode": "fixed", "fixedColor": "#9EB8E8"}}]),
    ]},
  "options": {"legend": {"showLegend": False, "displayMode": "list", "placement": "bottom"},
              "tooltip": {"mode": "multi", "sort": "desc"}},
  "description": "**AGP — Ambulatory Glucose Profile**: all days of the chosen period laid over one day, to show your "
    "*typical* day. Thick line = **median** (half of the readings at that time of day were higher, half lower); dark "
    "band = the middle half of the readings (**25–75 %**); light band = **5–95 %** (all but the most unusual).\n\n"
    "A narrow band = the same every day; a wide band = that time of day varies a lot. Dashed lines: 3.0 (very low), "
    "3.9 (low), 10.0 (high).\n\nPeriod: the **AGP days** selector at the top (14 / 30 / 90 days, like the phone; "
    "14 days is the clinical minimum). Same method as the phone's Stats › AGP: 15-minute slots, ±30 min smoothing, "
    "a slot needs ≥ 5 readings."})

# Table next to the donut: band (coloured), share, time per day, goal ✓ / ✗ (consensus goals), plus the two summary rows.
GOALS = {"vh": ("< 5 %", "<", 5.0), "lo": ("< 4 %", "<", 4.0)}
def goal_expr(key):
    if key not in GOALS: return '"–"'   # not "" — array.from treats it as missing ("column size mismatch")
    text, op, lim = GOALS[key]
    return 'if t.%s %s %s then "✓ %s" else "✗ %s"' % (key, op, lim, text, text)
TABLE_Q = ('import "array"\nimport "math"\nimport "strings"\n'
  'one = (x) => {\n  s = string(v: math.round(x: x * 10.0) / 10.0)\n  return if strings.containsStr(v: s, substr: ".") then s else s + ".0"\n}\n'
  'perday = (p) => {\n  m = int(v: math.round(x: p * 14.4))\n  h = m / 60\n'
  '  return if h > 0 then string(v: h) + " h " + string(v: m % 60) + " min" else string(v: m) + " min"\n}\n'
  + "t = " + tir_q[:tir_q.rindex("\n  |> rename(")] + "\n  |> findRecord(fn: (key) => true, idx: 0)\n")   # short keys vh, hi, …
# Values computed first (an "if" inside array.from rows gave "column size mismatch" in InfluxDB 2.8).
ROWS = [(n, "t." + k, goal_expr(k)) for k, n, _, _ in BANDS] + [
    ("Above 10.0 (high + very high)", "(t.hi + t.vh)", 'if t.hi + t.vh < 25.0 then "✓ < 25 %" else "✗ < 25 %"'),
    ("In 3.9–10.0 (in range + mid-high)", "(t.mh + t.ir)", 'if t.mh + t.ir > 70.0 then "✓ > 70 %" else "✗ > 70 %"')]
for i, (_, val, g) in enumerate(ROWS):
    TABLE_Q += "p%d = %s\nd%d = perday(p: p%d)\ng%d = %s\n" % (i, val, i, i, i, g)
TABLE_Q += "array.from(rows: [\n" + ",\n".join(
    '  {band: "%s", pct: p%d, perday: d%d, goal: g%d}' % (n, i, i, i) for i, (n, _, _) in enumerate(ROWS)) + "\n])"
def text_colour(value, colour, i):
    return {"type": "value", "options": {value: {"color": colour, "index": i}}}
panels.append({"id": next(pid), "type": "table", "title": "Share, time per day and goals", "datasource": DS,
  "gridPos": {"x": 7, "y": 16, "w": 17, "h": 9},
  "targets": [target(TABLE_Q)],
  "transformations": [{"id": "organize", "options": {
      "indexByName": {"band": 0, "pct": 1, "perday": 2, "goal": 3},
      "renameByName": {"band": "Range (mmol/L)", "pct": "Share", "perday": "Per day", "goal": "Goal"}}}],
  "fieldConfig": {"defaults": {"custom": {"align": "auto", "cellOptions": {"type": "auto"}, "inspect": False}},
    "overrides": [
      {"matcher": {"id": "byName", "options": "Range (mmol/L)"}, "properties": [
          {"id": "custom.cellOptions", "value": {"type": "color-text"}},
          {"id": "mappings", "value": [text_colour(n, col, i) for i, (_, n, _, col) in enumerate(BANDS)]
              + [text_colour("Above 10.0 (high + very high)", "#ccccdc", 5), text_colour("In 3.9–10.0 (in range + mid-high)", "#A9C4B0", 6)]}]},
      {"matcher": {"id": "byName", "options": "Share"}, "properties": [
          {"id": "unit", "value": "percent"}, {"id": "decimals", "value": 1}, {"id": "custom.align", "value": "right"},
          {"id": "custom.width", "value": 110}]},
      {"matcher": {"id": "byName", "options": "Per day"}, "properties": [{"id": "custom.align", "value": "right"}, {"id": "custom.width", "value": 150}]},
      {"matcher": {"id": "byName", "options": "Goal"}, "properties": [
          {"id": "custom.cellOptions", "value": {"type": "color-text"}}, {"id": "custom.width", "value": 130},
          {"id": "color", "value": {"mode": "fixed", "fixedColor": "#8e8e9e"}},   # "–" (no goal) in grey
          {"id": "mappings", "value": [
              {"type": "regex", "options": {"pattern": "^✓.*", "result": {"color": "#7DBF7A", "index": 0}}},
              {"type": "regex", "options": {"pattern": "^✗.*", "result": {"color": "#E89A9A", "index": 1}}}]}]},
    ]},
  "options": {"showHeader": True, "cellHeight": "sm", "footer": {"show": False, "reducer": ["sum"], "fields": ""}},
  "description": TIR_DESC + "\n\n**Per day** = the share as hours and minutes of an average day."})

# Status (bottom): how complete the data is
panels.append({"id": next(pid), "type": "row", "title": "Status", "collapsed": False, "panels": [],
  "gridPos": {"x": 0, "y": 52, "w": 24, "h": 1}})
panels.append({"id": next(pid), "type": "stat", "title": "Data (selected period)", "datasource": DS,
  "gridPos": {"x": 0, "y": 53, "w": 8, "h": 4},
  "targets": [target(STATS_HEAD + stats_q + '\n  |> keep(columns: ["readings", "coverage"])')],
  "fieldConfig": {"defaults": {"color": {"mode": "thresholds"}, "thresholds": thr([{"color": "#D7B4C4", "value": None}])},
    "overrides": [
      ov("readings", "Readings", "locale", 0),
      ov("coverage", "Recorded", "percent", 0, [{"color": "#E89A9A", "value": None}, {"color": "#7DBF7A", "value": 70}]),
    ]},
  "options": {"colorMode": "value", "graphMode": "none", "justifyMode": "center", "textMode": "value_and_name",
      "reduceOptions": {"calcs": ["lastNotNull"], "fields": "/.*/", "values": False}, "orientation": "vertical"},
  "description": "Readings in the time range and the share of its minutes with a reading (one per minute). Below 70 % the statistics above are less reliable (the phone's rule)."})

# Last reading (small, in Status — user 2026-12-07)
panels.append({"id": next(pid), "type": "stat", "title": "Last reading", "datasource": DS,
  "gridPos": {"x": 8, "y": 53, "w": 4, "h": 4},
  "targets": [target('from(bucket: "${bucket}")\n  |> range(start: -30d)\n  |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "mmol")\n  |> last()\n  |> map(fn: (r) => ({_time: r._time, _value: float(v: int(v: now()) - int(v: r._time)) / 60000000000.0}))')],
  "fieldConfig": {"defaults": {"unit": "m", "decimals": 0, "displayName": "ago", "color": {"mode": "thresholds"},
      "thresholds": thr([{"color": "#669664", "value": None}, {"color": "#E3C9A0", "value": 6}, {"color": "#E2A6A6", "value": 20}])}, "overrides": []},
  "options": {"colorMode": "value", "graphMode": "none", "justifyMode": "center", "textMode": "value_and_name",
      "reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False}, "orientation": "auto"},
  "description": "Minutes since the newest reading arrived (green ≤ 5 min)."})

# Time in ranges over the selected period (user 2026-12-11, sketch option B): 100 % stacked area of the five BANDS,
# each point = the shares in the window that ends there (rolling), so the bands move smoothly instead of jumping per
# bucket. Follows the time picker, sits right above the 14-day per-day bars. Window and step adapt to the range:
# ≤ 7 h → 1 h window, 5 min step · ≤ 30 h → 3 h, 15 min · ≤ 4 d → 24 h, 30 min · ≤ 8 d → 24 h, 1 h ·
# ≤ 31 d → 24 h, 3 h · ≤ 45 d → 24 h, 6 h · longer → 7 d, 12 h. Counts per band per step (empty steps = 0), then a
# moving sum over window ÷ step steps; data loaded from one window before the range so the first point is full.
# A point whose window holds no reading is empty (gap).
ROLL_KEYS = ["lo", "ir", "mh", "hi", "vh"]   # bottom to top
ROLL_Q = """import "date"
import "internal/debug"
start = v.timeRangeStart
stop = v.timeRangeStop
span = int(v: stop) - int(v: start)
win = if span <= int(v: 7h) then 1h else if span <= int(v: 30h) then 3h else if span <= int(v: 45d) then 24h else 7d
step = if span <= int(v: 7h) then 5m else if span <= int(v: 30h) then 15m else if span <= int(v: 4d) then 30m
  else if span <= int(v: 8d) then 1h else if span <= int(v: 31d) then 3h else if span <= int(v: 45d) then 6h else 12h
steps = int(v: win) / int(v: step)
from(bucket: "${bucket}")
  |> range(start: date.sub(d: win, from: start), stop: stop)
  |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "mmol")
  |> map(fn: (r) => ({_time: r._time, _start: r._start, _stop: r._stop, _value: 1.0,
       b: if r._value > 13.9 then "vh" else if r._value > 10.0 then "hi" else if r._value > 7.8 then "mh" else if r._value >= 3.9 then "ir" else "lo"}))
  |> group(columns: ["b"])
  |> aggregateWindow(every: step, fn: sum, createEmpty: true)
  |> fill(value: 0.0)
  |> movingAverage(n: steps)
  |> filter(fn: (r) => r._time >= start)
  |> group()
  |> pivot(rowKey: ["_time"], columnKey: ["b"], valueColumn: "_value")
  |> map(fn: (r) => {
""" + "".join("       %s = if exists r.%s then r.%s else 0.0\n" % (k, k, k) for k in ROLL_KEYS) + """       n = lo + ir + mh + hi + vh
       nul = debug.null(type: "float")
       return {_time: r._time,
""" + ",\n".join('         "%s": if n > 0.0 then %s * 100.0 / n else nul' % (BAND_BY_KEY[k][0], k) for k in ROLL_KEYS) + """}
     })"""
ROLL_ID = next(pid)
panels.append({"id": ROLL_ID, "type": "timeseries", "title": "Time in ranges over the selected period (rolling)", "datasource": DS,
  "gridPos": {"x": 0, "y": 25, "w": 24, "h": 8},
  "targets": [target(ROLL_Q)],
  # Stacking follows the field order: first = bottom.
  "transformations": [{"id": "organize", "options": {"indexByName": dict(
      [("_time", 0)] + [(BAND_BY_KEY[k][0], 1 + i) for i, k in enumerate(ROLL_KEYS)])}}],
  "fieldConfig": {"defaults": {"unit": "percent", "decimals": 0, "min": 0, "max": 100,
      "custom": {"drawStyle": "line", "lineWidth": 1, "fillOpacity": 85, "gradientMode": "none", "showPoints": "never",
                 "spanNulls": False, "lineInterpolation": "smooth", "stacking": {"mode": "normal", "group": "A"},
                 "axisSoftMin": 0, "axisSoftMax": 100}},
    "overrides": [color_override(BAND_BY_KEY[k][0], BAND_BY_KEY[k][1]) for k in ROLL_KEYS]},
  "options": {"legend": {"showLegend": False, "displayMode": "list", "placement": "bottom"}, "tooltip": {"mode": "multi", "sort": "none"}},
  "description": "**Time in ranges, rolling** over the dashboard's time range. Each point shows the shares of the "
    "**window that ends there** — 24 h for ranges from 2 to 45 days (3 h for a 24 h range, 1 h up to 7 h, 7 days for "
    "longer ranges) — so the bands move smoothly: a bad evening shows as a bulge that fades a day later.\n\n"
    "Bottom to top: low < 3.9 · in range 3.9–7.8 · mid-high 7.9–10.0 · high 10.1–13.9 · very high > 13.9 (on the "
    "displayed value). Goal: green + yellow (3.9–10.0) > 70 %. Empty where the window holds no reading."})

# Day marks on the glucose curve (user 2026-12-11, sketch option 2a + shade C): Grafana's built-in time regions
# (annotations of the "-- Grafana --" datasource), on the glucose panel (and the rolling TIR panel). Weekend Sat 00:00 → Mon 00:00 as a faint
# mauve tint, a thin line at every midnight (a region without an end = a point). The dashboard's time zone (browser).
WEEKEND_FILL = "#61555E"  # Grafana ignores the alpha and fills regions at 10 %: this dimmed mauve gives ≈ mauve #D7B4C4 at 4 % (sketch C)
MIDNIGHT_LINE = "rgba(204, 204, 220, 0.3)"
def time_region(name, colour, region):
    return {"name": name, "enable": True, "hide": True, "iconColor": colour,
            "datasource": {"type": "datasource", "uid": "grafana"},
            "filter": {"exclude": False, "ids": [GLUCOSE_ID, ROLL_ID]},
            "target": {"queryType": "timeRegions", "refId": "Anno", "limit": 100, "matchAny": False, "tags": [],
                       "timeRegion": dict(region, timezone="browser")}}

# Notes (2026-12-17): the phone writes `note,user=U,id=N text="…",deleted=false[,category="…"] <ms>`. An edit rewrites
# the same point; a moved or deleted note gets `deleted=true` at its old time — same series and time, so InfluxDB
# merges the fields and the point reads deleted. Newlines arrive as the two characters \n ⇒ shown as " / ".
# Shown as annotations on the glucose graph (mauve, hover = time + text) and in a Notes table right under it with the
# glucose value of the same minute.
# Categories (phone 2026-12-17, sketch Cat1): `category` = key (empty/missing = none), `bg_mgdl` = meter value of a
# BG check (0/missing = none). Every row gets: note (plain text), label (category name), meter (mmol/L, 0 = none)
# and summary = "BG check 9.4 mmol/L · text" like the phone's chart bubble (the category name if there's no text);
# strip = the summary with the category in front ("Meal · Pizza") for the notes strip.
NOTE_LABELS = [("bg_check", "BG check"), ("meal", "Meal"), ("exercise", "Exercise"), ("alcohol", "Alcohol"),
               ("sensor", "Sensor"), ("other", "Other")]
NOTES_BASE = """import "strings"
import "math"
from(bucket: "${bucket}")
  |> range(start: v.timeRangeStart, stop: v.timeRangeStop)
  |> filter(fn: (r) => r._measurement == "note" and r.user == "${user}")
  |> pivot(rowKey: ["_time"], columnKey: ["_field"], valueColumn: "_value")
  |> filter(fn: (r) => exists r.text and (not exists r.deleted or r.deleted == false))
  |> map(fn: (r) => {
       note = strings.replaceAll(v: r.text, t: "\\\\n", u: " / ")
       cat = if exists r.category then r.category else ""
       label = """ + " else ".join('if cat == "%s" then "%s"' % kv for kv in NOTE_LABELS) + """ else ""
       meter = if exists r.bg_mgdl then math.round(x: float(v: r.bg_mgdl) / 18.0182 * 10.0) / 10.0 else 0.0
       ms = string(v: meter)
       bg = if meter > 0.0 then "BG check " + (if strings.containsStr(v: ms, substr: ".") then ms else ms + ".0") + " mmol/L" else ""
       summary = if bg != "" and note != "" then bg + " · " + note else if bg != "" then bg else if note != "" then note else label
       // the strip starts with the category (user 2026-12-17): "Meal · Pizza"; a BG check's summary already says it
       strip = if label == "" or strings.hasPrefix(v: summary, prefix: label) then summary else label + " · " + summary
       return {_time: r._time, note: note, label: label, meter: meter, text: summary, strip: strip}
     })
  |> group()"""
NOTES_ANNO_Q = NOTES_BASE + """
  |> keep(columns: ["_time", "text"])"""
NOTES_TABLE_Q = """import "join"
import "date"
""" + NOTES_BASE + """
  |> map(fn: (r) => ({r with m: date.truncate(t: r._time, unit: 1m)}))
  |> keep(columns: ["_time", "m", "note", "label", "meter"])
  |> join.left(
       right: from(bucket: "${bucket}")
         |> range(start: v.timeRangeStart, stop: v.timeRangeStop)
         |> filter(fn: (r) => r._measurement == "glucose" and r.user == "${user}" and r._field == "mmol")
         |> group()
         |> map(fn: (r) => ({m: date.truncate(t: r._time, unit: 1m), mmol: r._value})),
       on: (l, r) => l.m == r.m,
       as: (l, r) => ({_time: l._time, mmol: r.mmol, meter: l.meter, label: l.label, note: l.note}))
  |> sort(columns: ["_time"], desc: true)"""
NOTE_COLOUR = "#D7B4C4"   # mauve, the phone's note markers
GLUCOSE_STEPS = [{"color": "#9EB8E8", "value": None}, {"color": "#94D3CC", "value": 2.95}, {"color": "#7DBF7A", "value": 3.85},
                 {"color": "#E8D58C", "value": 7.85}, {"color": "#E89A9A", "value": 10.05}, {"color": "#FF4D55", "value": 13.05}]
# Notes strip (user 2026-12-17, sketch "Notes strip"): a state timeline right under the graph, same time axis, each
# note a mauve box with its text from its time until the next note, at most 3 h. Only notes inside the time range
# (same range as the graph). Box ends: an empty-text row (drawn transparent; null rows crash InfluxDB 2.8's union) at note + 3 h, emitted only when the next note is later than that
# (elapsed() on the next note gives the gap) and after the last note.
NOTES_STRIP_Q = """import "date"
""" + NOTES_BASE.replace("from(bucket", "notes = from(bucket", 1) + """
  |> map(fn: (r) => ({_time: r._time, text: r.strip}))
  |> sort(columns: ["_time"])
ends = notes
  |> elapsed(unit: 1m)
  |> filter(fn: (r) => r.elapsed > 180)
  |> map(fn: (r) => ({_time: time(v: int(v: r._time) - r.elapsed * 60000000000 + int(v: 3h)), text: ""}))
last = notes
  |> last(column: "_time")
  |> map(fn: (r) => ({_time: date.add(d: 3h, to: r._time), text: ""}))
union(tables: [notes, ends, last])
  |> sort(columns: ["_time"])
  |> rename(columns: {text: "Notes"})"""
STRIP_H, NOTES_H = 2, 7
for pnl in panels:   # strip + table go right under the glucose graph (y 16): move everything below them down
    if pnl["gridPos"]["y"] >= 16:
        pnl["gridPos"]["y"] += STRIP_H + NOTES_H
panels.append({"id": next(pid), "type": "state-timeline", "title": "", "datasource": DS,
  "gridPos": {"x": 0, "y": 16, "w": 24, "h": STRIP_H},
  "targets": [target(NOTES_STRIP_Q)],
  "fieldConfig": {"defaults": {"color": {"mode": "fixed", "fixedColor": NOTE_COLOUR},
      "custom": {"fillOpacity": 30, "lineWidth": 0, "spanNulls": False},
      "mappings": [{"type": "special", "options": {"match": "empty", "result": {"color": "transparent", "text": " ", "index": 0}}}]},
    "overrides": []},
  "options": {"showValue": "always", "alignValue": "left", "rowHeight": 0.9, "mergeValues": False,
      "legend": {"showLegend": False, "displayMode": "list", "placement": "bottom"}, "tooltip": {"mode": "single", "sort": "none"}},
  "description": "Notes in the time range, each from its time until the next note (at most 3 h). Hover for the whole text."})
panels.append({"id": next(pid), "type": "table", "title": "Notes", "datasource": DS,
  "gridPos": {"x": 0, "y": 16 + STRIP_H, "w": 24, "h": NOTES_H},
  "targets": [target(NOTES_TABLE_Q)],
  "transformations": [{"id": "organize", "options": {
      "indexByName": {"_time": 0, "mmol": 1, "meter": 2, "label": 3, "note": 4},
      "renameByName": {"_time": "Time", "mmol": "Sensor", "meter": "Meter", "label": "Category", "note": "Note"}}}],
  "fieldConfig": {"defaults": {"custom": {"align": "left", "cellOptions": {"type": "auto"}, "inspect": True, "filterable": False}},
    "overrides": [
      {"matcher": {"id": "byName", "options": "Time"}, "properties": [
          {"id": "unit", "value": "time:ddd D MMM  HH:mm"}, {"id": "custom.width", "value": 150}]},
      {"matcher": {"id": "byRegexp", "options": "Sensor|Meter"}, "properties": [{"id": "unit", "value": "mmol/L"}]},
      {"matcher": {"id": "byName", "options": "Meter"}, "properties": [
          {"id": "mappings", "value": [{"type": "value", "options": {"0": {"text": " ", "color": "transparent", "index": 0}}}]}]},
      {"matcher": {"id": "byRegexp", "options": "Sensor|Meter"}, "properties": [
          {"id": "decimals", "value": 1}, {"id": "custom.width", "value": 110}, {"id": "noValue", "value": "–"},
          {"id": "color", "value": {"mode": "thresholds"}}, {"id": "thresholds", "value": thr(GLUCOSE_STEPS)},
          {"id": "custom.cellOptions", "value": {"type": "color-text"}}]},
      {"matcher": {"id": "byName", "options": "Category"}, "properties": [{"id": "custom.width", "value": 120}]},
    ]},
  "options": {"showHeader": True, "cellHeight": "sm", "footer": {"show": False}},
  "description": "Notes from the phone (Notes tab, or + on the chart) in the dashboard's time range, newest first, "
    "with the sensor's reading of the same minute, the meter value of a BG check and the category. They are also the mauve marks on the glucose graph (hover for the text). "
    "Line breaks are shown as \" / \"; deleted notes are left out."})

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
    {"name": "agp", "type": "custom", "label": "AGP days", "query": "14,30,90", "includeAll": False, "multi": False,
     "current": {"text": "14", "value": "14"},
     "options": [{"text": v, "value": v, "selected": v == "14"} for v in ["14", "30", "90"]]},
    {"name": "user", "type": "query", "label": "User", "datasource": DS, "refresh": 2, "sort": 1, "includeAll": False, "multi": False,
     "query": 'import "influxdata/influxdb/schema"\nschema.tagValues(bucket: "${bucket}", tag: "user", predicate: (r) => r._measurement == "glucose", start: -365d)',
     "definition": "user tag values", "current": {}, "options": []},
  ]},
  "annotations": {"list": [time_region("Weekend", WEEKEND_FILL, {"from": "00:00", "fromDayOfWeek": 6, "to": "00:00", "toDayOfWeek": 1}),
                           time_region("Midnight", MIDNIGHT_LINE, {"from": "00:00"}),
                           {"name": "Notes", "enable": True, "hide": False, "iconColor": NOTE_COLOUR, "datasource": DS,
                            "filter": {"exclude": False, "ids": [GLUCOSE_ID]},
                            "target": {"query": NOTES_ANNO_Q, "refId": "Notes"}}]},
  "panels": panels,
}
json.dump(dash, open(sys.argv[1], "w"), indent=2, ensure_ascii=False)
