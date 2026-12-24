# LinxLogger

An Android app that reads glucose data from a **Linx CGM** sensor **in parallel with the official Linx app**, stores it on the phone and uploads it to your own InfluxDB + Grafana server.

The official Linx app keeps working exactly as before: LinxLogger only reads, never starts or stops a sensor session, and relies on the pairing the Linx app already made.

> ⚠️ **Not a medical device.** LinxLogger is a personal hobby project. Do not use it for treatment decisions — the official Linx app remains the primary source for readings and alarms.

---

## Features

✅ = working, verified on a phone · 🧪 = implemented, not yet verified on a phone · 🔜 = planned

### Screens
- ✅ **Dark "Muted Wine" look** — near-black background, soft pastel accents; the same on every phone (not taken from the wallpaper).
- ✅ **Title bar in the colour of the current reading** (on every tab) — with the drop icon; burgundy until the first reading arrives.
- ✅ **Bottom navigation** — Glucose · Notes · Stats (Notes since 2026-12-17); **Settings** opens from the gear at the top right (its own page with a back arrow; a red dot on the gear when background running isn't allowed — since 2026-12-17):
  - **Glucose** (default) — current value on a card coloured by range (blue < 3.0, turquoise 3.0–3.9, green 3.9–7.8, yellow 7.8–10.0, red 10.0–13.0, bright alarming red > 13.0 mmol/L; grey when the reading is old or the sensor reports a fault), trend and age, sensor warnings; right under it one card with the last 24 hours of readings as a **chart** (line coloured by range like the card, target range 3.9–10.0 mmol/L shaded, the tight range 3.9–7.8 a little stronger, gaps shown as breaks) or as a **list** of the last hour with **Show all** for the whole day — switch with the button next to the heading. The whole tab scrolls; the chart has a fixed height. Chart range buttons **2 h · 8 h · 24 h · 7 d · 14 d** (7 and 14 days show every stored reading, also across a sensor change, with the days under the axis); pinch to zoom (1 h – 14 days), drag sideways to look back, double-tap or **now ›** to return (zoomed in to 3 h or less, every reading is a small dot on the line). **Tap** anywhere on the chart to see the closest reading's exact value and time in a small popup (tap it again to hide it; dragging and pinching work as before). Zoomed in to a day or less, the chart says **which day** you are looking at: "‹ 12.06 Sat" at its left edge, and a dashed line at midnight with the new day "12.07 Sun ›". Under the chart (2026-12-17: chart 50 % taller), **Min · Avg · Max** of the readings currently in view, coloured by range, with the time span and how many readings they cover; they follow the chart 1 second after you stop zooming or moving it (🧪 not yet seen on the phone). Below that: the **24-hour average** and the **overnight average (03:00–07:00)**, each on a small scale numbered 3 to 10: green = typical for people without diabetes (5.0–5.8 and 3.9–5.5 mmol/L), yellow behind it = the usual target with diabetes (24 h average up to 8.6 ≈ estimated HbA1c 7 %; fasting/overnight 4.4–7.2). The 24-hour bar also shows how much glucose moved: a bracket around the average where about two-thirds of the readings were (average ± SD), and under it two coloured chips — **SD** (steady below 2.0 · moderate 2.0–3.0 · large above 3.0 mmol/L) and **CV** (stable below 36 % · borderline 36–40 % · large swings above 40 %). Below that, **time in range for the last 24 hours** as a small vertical bar: low < 3.9 · mid 3.9–7.8 · mid-high 7.8–10.0 · high > 10.0 mmol/L with the % of each, plus mid + mid-high together (3.9–10.0, the usual target for people with diabetes). No connection controls here; a one-line notice appears if readings aren't flowing.
  - ✅ **Notes** — your own notes with a time and a text (e.g. "Pizza, 2 slices"), newest first and grouped by day, each with the glucose value at that time in its range colour and "waiting to upload" until the server has it. **New note** adds one at the current time; tap a note to change its text or time (date, then time) or delete it (with **Undo**). An optional **category** per note — BG check · Meal · Exercise · Alcohol · Sensor · Other — picked with one tap (shown with its icon in the list and on the chart markers); a **BG check** can hold the value from a fingerstick or another meter (mmol/L), which is listed next to the sensor's value (since 2026-12-17; a BG check from the phone shown in Grafana on the NAS). On the **Glucose** chart, tap a point and then the round **+** next to the value to write a note for that moment; notes show as small markers along the top of the chart (close ones share a marker with a count) — tap one to read it, tap the note to edit it. Notes are uploaded to the server with the readings; in Grafana they appear as marks on the glucose graph, as a strip right under the graph with each note's category and text in a box (e.g. "Meal · Pizza") (cut short when notes are close together or the range is long; hover for the whole note), and in a **Notes** table under that, with the sensor's value at that minute, the meter value of a BG check and the category (on the NAS since 2026-12-17, real notes shown). Verified on the phone 2026-12-17: add, edit, move and delete, all uploaded and shown correctly in Grafana.
  - **Stats** — four pages as sub-tabs at the top (tap or swipe sideways): AGP · TIR · Variability · GMI (opens on AGP). Each page ends with a one-line explanation; tap "What does this mean?" for the details.
    - **TIR** (time in range) — the share of readings in five ranges, the same as on the Grafana dashboard (very high · high · mid-high 7.9–10.0 · in range 3.9–7.8 · low), for the last 7, 14, 30 or 90 days: big "% in 3.9–10.0", a coloured bar, each range with its time per day and the goal (✓ / ✕), the totals above 10.0 and in 3.9–10.0, and one bar per day (with the % in 3.9–10.0 on top for 7 and 14 days; today and days with too few readings faded).
    - **Variability** — how steady glucose is: the **CV** (spread ÷ average, target below 36 %) for the last 7, 14, 30 or 90 days in green / yellow / red, the spread (standard deviation) and average with the estimated HbA1c (GMI, from 14 days), this week vs the week before, and a CV trend over 30, 60 or 90 days (one dot per day plus a 7-day line). Values appear once at least 70 % of the readings of a period are there.
    - **GMI** — the estimated HbA1c from the average glucose for the last 14, 30 or 90 days (green below 7 %, yellow 7–8 %, red above 8 %) with mmol/mol, a clear note that it is an estimate and not a lab HbA1c, how many of the last 90 days have enough data, the 90-day average glucose trend, monthly GMI for the last 12 months, and a GMI → HbA1c table.
    - **AGP** (Ambulatory Glucose Profile, the standard report doctors use) — all days of the last 14, 30 or 90 days laid over one 24-hour timeline: median line, the typical range (25–75 %) and the extremes (5–95 %), lines at 3.0, 3.9 and 10.0, night and meal times shaded; plus days, average, GMI and CV, and time in the five standard ranges (very low · low · in range · high · very high) as a donut with the goals. Marked as preliminary until 14 days have enough readings; the GMI shows only from then on.
  - **Settings** (gear, top right) — first the **sensor** (green / amber / red status dot, sensor name and day, Connect / Disconnect, Change sensor) and an **Event log** row ("Last reading 22:47") that opens the full Bluetooth log on its own screen, with "Refresh now" there; then a short menu — **Alarms · Server upload · Background running · Storage** — each row with a one-line summary (e.g. "Urgent low < 3.0", "synced 22:47 · 0 waiting") that opens its own page (back arrow / Back to return). A red dot on the tab while Android may stop the app.

- ✅ **Large system font sizes** — checked at 1.3×: nothing cut off or overlapping; the AGP donut moves above its table, and a few fixed-size pieces (24-hour time-in-range bar, Stats tab names) stop growing above 1.3×.
- 🧪 **AGP tab** — daily pattern over 24 hours (see above); usable from the first day, reliable from 14 days.
- 🧪 **TIR tab** — time in range per period and per day (see above).
- 🧪 **GMI tab** — estimated HbA1c per period and month (see above); the first value appears after 14 days of readings.
- 🧪 **Variability tab** — CV, spread, average + estimated HbA1c and the CV trend (see above); needs at least 7 days of readings before the first values appear.
- 🧪 **App icon** — the drop from the navigation bar on burgundy; also as a themed (single-colour) icon on Android 13+.

### Sensor connection
- ✅ **Runs alongside the Linx app** — both apps are connected to the sensor at the same time; the Linx app is not disturbed.
- ✅ **No pairing of its own** — uses the bond the Linx app created (the sensor accepts only paired phones).
- ✅ **Finds the sensor automatically** — picks the Linx sensor the Linx app is connected to, or the saved one; asks only if it can't decide.
- ✅ **Sensor picker** — choose a sensor manually from paired and nearby devices.
- ✅ **Remembers the sensor** and connects on app start.
- ✅ **Switches to a new sensor automatically** when the Linx app starts using a different one (verified at a real sensor change). While the new sensor isn't started yet the app says "New sensor not started yet — start it in the Linx app" and waits; during the 1-hour warm-up the card, Settings and the notification say "Sensor warming up — first reading around 20:16 (in N min)" until the first reading arrives.

### Glucose readings
- ✅ **One reading per minute**, about 5 seconds after the sensor stores it.
- ✅ **Same values as the Linx app** — decoded from the standard Bluetooth CGM profile, every record checksum-verified.
- ✅ **Displayed in mmol/L** (one decimal); raw mg/dL kept internally.
- ✅ **Trend arrow** (⇈ ↑ ↗ → ↘ ↓ ⇊) computed from the last 15 minutes, using the usual CGM steps of 1 / 2 / 3 mg/dL per minute; 🧪 shown large right next to the value in the app.
- 🧪 **Expanded notification** (pull down / tap the arrow): under the usual row, a full-width chart of the last 3 hours (line coloured by range, target band shaded).
- 🧪 **Sensor time left** on the value card, on its own line under "just now": "4 days left" (whole days rounded up, like the Linx app), in the last day "3 hrs left" / "40 min left" (then bold), and "Sensor ended" afterwards. Calculated from the sensor's session start + its 15-day run time.
- 🧪 **15-minute change** at the right edge of the value card: the change since the reading 15 minutes earlier, always with its sign (e.g. +1.2 mmol/L), and an upright bar showing how fast it is changing: a square bar with a thin white border that runs from soft mint (steady, around 0, marked by a thin white line in the middle) through a light neutral to brick red at both ends (very fast; falling turns red sooner than rising), with a black line at the current change (look since 2026-12-17, no pointer). The middle is stretched so small changes are easy to see: steady (±0.5) takes 40 % of the bar, the rarer fast changes are squeezed towards the ends, with small ticks at the limits (changing from ±0.5, fast from +1.5 / −1.0, very fast above +2.5 / below −1.5). The same bar is in the notification (since 2026-12-17). Hidden when there's no reading 13–17 min earlier, on old data or when the sensor reports a fault. Also in the ongoing notification (number + bar at the right; hidden while the notification shows a status such as "reconnecting").
- ✅ **Sensor warnings** — low/high, rapid change, out of range, battery low, sensor malfunction; values from a faulty sensor are greyed out.
- ✅ **Sensor day** — "Sensor day X of 15 · ends …".

### History & storage
- ✅ **Readings saved on the phone** (local database) — survive app restarts and crashes.
- ✅ **Gaps are filled automatically** — after an outage the missed readings (up to 24 h) are fetched from the sensor's own memory.
- ✅ **History list** — last 24 hours, newest first, with "N min missing" rows for gaps and ⚠ on flagged readings.
- ✅ **Private** — readings and settings are excluded from Google backup and phone-to-phone transfer.
- 🧪 **Bounded storage** — every reading kept for 90 days, then one summary per hour kept for good (average, lowest/highest value and the minutes in each range, so time in range stays exact) — about 20 MB plus 1 MB per year. Readings not yet uploaded stay in full detail until uploaded (up to 180 days). Tidied up automatically once a day; Settings shows how much is stored. (Tested with simulated data; the first real tidy-up happens after 90 days.)

### Reliability
- 🧪 **Pause when no sensor is worn** — after 7 days without a sensor (change it in Settings › Pause without sensor, 1–30 days) the app stops running in the background: no notification, no alarms, no battery use. Readings stay on the phone and still finish uploading. The Glucose tab and Settings say "Paused — no sensor since …". It continues when you open the app after the Linx app has connected a new sensor (checked every 30 s while the app is open), or when you choose a sensor yourself.
- ✅ **Runs in the background** — foreground service with a silent, ongoing notification.
- ✅ **Glucose notification** — the value in large type (e.g. **5.6 →** mmol/L) on the same range colour as the app's glucose card (grey when old or faulty, burgundy before the first reading); shows "last reading 12 min ago" when data is stale. Also visible on the lock screen.
- ✅ **Works with the screen off and in Doze** (deep sleep) — verified with forced Doze: no missed readings.
- ✅ **Watchdog** — wakes the app every ~5 minutes; restarts monitoring if Android killed the app.
- ✅ **Starts by itself** after an app update and after a phone reboot.
- 🧪 **Reconnects without getting in the Linx app's way** — after a signal drop LinxLogger waits until the Linx app has reconnected to the sensor, then joins within seconds. It never reconnects on its own, so the Linx app can't be locked out (this happened once and is fixed).
- ✅ **Makes room if the Linx app drops out** — every 10 minutes LinxLogger lets go of the sensor for a moment to check the Linx app is still connected. If it isn't, LinxLogger stays off the sensor so the Linx app can find it again, then rejoins. (Once the Linx app lost its connection while LinxLogger kept the sensor busy, and couldn't reconnect for over 20 minutes.)
- 🧪 **Bluetooth off/on** — waits and reconnects when Bluetooth comes back.
- ✅ **Sensor end detection** — recognises an expired or stopped session and asks for a new sensor instead of retrying forever (verified when a sensor's 15 days ran out).

### Alarms
- 🧪 **Low / high glucose alarms** — urgent low (below 3.0, on by default), low (below 3.9), high (above 13.0), signal loss (no reading for 20 min), falling / rising fast. Each can be switched on or off, with its own threshold (mmol/L) and snooze time, in Settings.
- 🧪 **No false alarms** — low and high need two readings in a row, an alarm ends only once the value is clearly back in range, and old, backfilled or faulty readings never alarm.
- 🧪 **Snooze** from the notification (swiping it away also snoozes); the alarm comes back if glucose is still out of range. Without a reaction it repeats every 5 minutes.
- 🧪 **Urgent low is loud** — alarm sound that keeps ringing until touched, full screen over the lock screen; can sound through Do Not Disturb if you allow it for that alarm in Sound settings.
- 🧪 **Works with the screen off** — checked with every new reading; "Test alarm" button in Settings.
- 🧪 **Alarms on the watch** — in Settings › Watch alerts choose which alarms also show on the watch, where they vibrate (urgent low longer) and repeat with the phone. They use the same thresholds and snooze as on the phone and are all off by default; Snooze on the watch snoozes the phone too. The "Send test alert to watch" button works on the watch; a real alarm on the watch hasn't been tried yet. The watch app has one screen to allow notifications.
- Clearly labelled "LinxLogger" — a backup to the Linx app's own alarms, which stay the primary ones.

### Battery
- ✅ **Battery check card** — warns if Android may stop the app in the background, with one-tap fixes.
- ✅ **Phone-specific tips** for Samsung, Xiaomi and Huawei.
- ✅ **Battery friendly** — no permanent wake locks; the phone is woken only briefly once a minute.

### Server
- ✅ **Upload to InfluxDB** — Settings › Server upload: server address, organisation, bucket, this phone's write token (hidden, Show/Hide) and a user name; **Test connection** checks all of them without storing anything. On the phone: the whole history (3½ days) arrived in about a second, and each new reading appears in InfluxDB a few seconds after the sensor stores it.
- ✅ **Upload queue** — new readings are sent within about a minute when the server is reachable; away from home they wait and everything is sent once back (oldest first, in batches, no duplicates), with trend arrows. The status shows "synced 23:42 · 0 waiting" or "Server not reachable · 1 234 waiting since 3 Dec". Changing the server sends everything still on the phone again, without duplicates. (Catching up after time away from home is not tested yet.)
- 🧪 **Multiple users** — each phone has its own token and uploads under its own user name; Grafana has a User list.
- 🧪 **Nothing lost while away** — while upload is set up, readings that haven't reached the server are kept in full detail (up to 6 months) instead of being summarised per hour after 90 days.
- ✅ **Grafana dashboard** — a top row of gauges: current value in the phone's range colours, the 15-minute change (as in the notification), and for the chosen period the average (on the phone's typical / with-diabetes scale), SD, CV and estimated HbA1c (GMI, only from 14 days with 70 % recorded) — each with an explanation on hover. Below: the glucose curve coloured by range like the phone's chart, with the target range shaded, weekends faintly tinted and a thin line at each midnight, time in ranges as a donut with a table beside it (very high, high, mid-high 7.8–10.0, in range 3.9–7.8, low: share, time per day and ✓ / ✗ against the usual goals), a bar per day for the last 14 days in the same five ranges (like the phone's TIR page: the date and % in 3.9–10.0 under each bar, today and days with too few readings faded) and the AGP — your typical day over the last 14, 30 or 90 days (median and bands, as on the phone); a Status row with the number of readings, % recorded and minutes since the last reading.
- 🧪 **Grafana: time in ranges over the selected period** — above the 14-day bars, the five ranges as a stacked area that follows the dashboard's time range: each point shows the last 24 hours up to that moment (3 h for a 24 h view, 7 days for long ranges), so you see time in range improving or getting worse. Checked on the notebook with test data; deployed to the NAS 2026-12-11.
- ✅ **One-command server setup** — `server/influx/setup.sh` creates the bucket, one write token per person, Grafana's read token, the datasource and the dashboard, then tests them; running it again changes nothing, and after a disaster it rebuilds everything. `backup.sh` makes a full backup.
- ✅ **Local test server** — a Docker Compose file with InfluxDB 2.8 and Grafana 10.0.3 (the same versions as on the NAS) for testing on a computer.

### Testing
- 🧪 **Test mode** — a separate app, **LinxLogger Mock**, that runs on an emulator without Bluetooth or a sensor. A simulated sensor plays repeatable glucose scenarios — normal day, fast rise and fall, lows and highs, gaps and a lost connection, duplicated or broken data, sensor errors, the session ending — chosen in Settings › Mock data, live or sped up (a day in 24 or 4 minutes), with a button to send one reading of your choice (e.g. to trigger an alarm). It installs next to the real app and never mixes with your real readings; uploads from it always go to the user "mock". Checked on an emulator.

### Planned
- 🔜 **Daily Google Sheets export** — every night the server copies yesterday's readings and a daily summary (average, time in range, estimated HbA1c, CV) into a Google Sheet, one tab per month.
- 🔜 **Always-on server** on a Synology NAS at home, using its existing InfluxDB and Grafana (nothing new to run).
- 🧪 **Upload from anywhere** via Tailscale (a private network between the phone and the NAS, no router changes): the phone uploads to the NAS's Tailscale address, and Grafana opens on mobile data too. Set up 2026-12-11; a full day away from home is not tested yet.
- 🧪 **Glucose on the watch face** (Galaxy Watch 4, first version) — pick "LinxLogger · Glucose" in any slot of your watch face (long-press › Customize), like Steps or Weather: it shows the current value with its trend arrow, e.g. `6.8↗` (`6.8!` when the sensor reports a fault). More complications for round gauge slots: **glucose** on a 2–15 mmol/L arc, the **15-minute change** on a −3…+3 arc (0 in the middle, `+0.4`), **time in range** for the last 24 hours (3.9–10.0, `82%`) and the **24-hour average** (3–10 mmol/L), plus the **age of the reading** (`3m`, counted by the watch itself), and (experimental) a **3-hour mini graph** as a small picture for image slots, each with the phone's colours where the watch face shows them. The phone sends it over Bluetooth only when the value changes (and every 10 minutes), only while the watch is connected, and at once when it reconnects; nothing runs on the watch in between. 15 minutes after the reading, or as soon as monitoring stops, the watch shows `--` — it never shows an old value as current. Works on the Galaxy Watch 4 (Wear OS 6) with a watch face that accepts other apps' complications (e.g. Samsung's "Gradient Info Board" — the built-in Premium Analog and Basic Dashboard only offer Samsung's own); that face needed its "complication data" permission granted once. Expiry to `--` and reconnecting not checked yet.
- 🧪 **LinxLogger watch face** (Galaxy Watch 4) — its own face: a big clock, under it the date and the steps (with a shoe icon); the **last 3 hours as a graph** across the lower half (range colours, target bands, like the phone's chart) with the glucose value in its range colour, the trend arrow and the reading's age over its top on a see-through background; the whole left edge is the **15-minute change bar** from the phone bent into an arc (green in the middle, red towards fast changes, a pointer at the current change); on the right the 24-hour average and the watch battery (design H, 2026-12-17). Every glucose part is a normal complication slot, so it can be swapped for something else. **Old or missing value** (2026-12-17): the last value always stays; after 5 minutes without a new reading it is dimmed with a short reason under it ("Waiting for the next reading"); from 15 minutes the change arc and its pointer are dimmed too, an amber tag says how old it is ("32m old") and the reason says why — "Sensor out of reach of the phone", "Phone out of reach", "Bluetooth is off on the phone", "Monitoring stopped on the phone"; a red "SENSOR ENDED" tag when the session is over; for a new sensor "Warming up" with the time of the first reading. The phone now sends every new reading to the watch. Checked on the watch with simulated states; a real outage and the dimmed always-on look are not checked yet.
- 🔜 **Galaxy Watch 4, more** — sent from the phone (no network needed on the watch): a details screen on tap, gentle vibration alerts (falling fast, low, no reading) and a tile with a 3-hour mini chart. Greys out when the reading is older than 15 minutes (adjustable in Settings), never shows an old value as current.
- 🔜 **Extras** — CSV export, optional mg/dL display.

---

## Requirements
- Android 8.0 (API 26) or newer.
- The official **Linx app installed and paired** with the sensor.
- Permissions: Nearby devices (Bluetooth) — required; Notifications — recommended.
- Recommended: allow the app to run in the background without battery restrictions (the app shows how).

## Building
1. Copy `local.properties.example` to `local.properties` and set `sdk.dir`. `LINX_DEVICE_MAC` is optional (only a last-resort fallback — the app finds the sensor itself). `local.properties` is git-ignored; never commit it.
2. Build and install the real app: `./gradlew :app:installRealDebug` (the test app with the simulated sensor: `:app:installMockDebug`)
3. Unit tests: `./gradlew :app:test` (both builds; the test app adds the scenario tests)

## Tech
Kotlin · Jetpack Compose · Android BLE (GATT) · Room · DataStore · WorkManager · Retrofit/OkHttp · foreground service · AlarmManager watchdog.
Protocol details and design notes are in [`CLAUDE.md`](CLAUDE.md).
