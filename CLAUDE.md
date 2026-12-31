# LinxLogger — Project Context for Claude Code

## Goal
Build an Android app that reads glucose data from a Linx CGM in **parallel** with the official Linx app, then sends the data to a custom server. The official app must remain completely unaffected.

## Stack
- Language: Kotlin
- UI: Jetpack Compose
- Min SDK: 26 (Android 8)
- Package: `com.example.linxlogger`

## Conventions
- **Keep `README.md` up to date.** It is the user-facing feature list (✅ verified on a phone / 🧪 implemented, not verified / 🔜 planned). Whenever a feature is added, changed, removed or verified on device, update its line in the same change — before committing. Plain language, no protocol details (those belong here in CLAUDE.md), and never the real MAC or sensor serial.
- **Units: always display mmol/L** (1 decimal). The CGM reports mg/dL; convert with `mg/dL ÷ 18.0182` (`MGDL_PER_MMOL` in `CgmParser.kt`). Store/transmit raw mg/dL internally, convert only for display. **The Linx app divides by a flat 18**, so for some readings it shows 0.1 more (e.g. 127 mg/dL: 7.048 → our 7.0, Linx 7.1; most values match). **Decided 2026-12-06: keep 18.0182** — don't switch to 18 to match the Linx app.
- **Colours: fixed dark "Muted Wine" scheme** (`ui/theme/Color.kt`), always dark, no dynamic colour. Use theme colours (`MaterialTheme.colorScheme.*`) or the named constants — no ad-hoc hex values in screens. The glucose value card, top bar, notification and chart line are coloured by **six range bands on the displayed value** (`GlucoseRange`; grey when > 5 min old or severe). Exact colours, band limits, app/notification icon decisions and rejected options: **[docs/ui-design.md](docs/ui-design.md)** — read it before touching colours or icons.
- **Never write to the CGM Specific Ops Control Point (`0x2AAC`)** — start/stop session commands would disrupt the Linx app's sensor session. Reads, CCCD writes and RACP *report* requests are safe.
- Unit tests for protocol code use real captured bytes (`app/src/test/.../CgmParserTest.kt`). Run with `./gradlew :app:testRealDebugUnitTest` (real build) and `:app:testMockDebugUnitTest` (adds the M19 scenario tests in `app/src/testMock/`); `./gradlew :app:test` runs both. Since M19 every Gradle task carries the flavor (`installRealDebug`, `assembleMockDebug`, …).
- adb is at `~/Library/Android/sdk/platform-tools/adb` (not on PATH). Test phone: Samsung; its USB connection drops occasionally — check `adb devices` before installing (an `adb` command without a device blocks on "waiting for device"). The user often handles the phone while tests run; avoid automated taps unless needed, and `adb shell input tap` can double-fire.

## BLE Research Findings
- **Parallel BLE connection confirmed** — both the Linx app and our app connect simultaneously; Android multiplexes both GATT clients over one link
- **Bonding required** — the CGM disconnects unknown clients immediately; it only accepts bonded devices
- **Bond is system-wide** — Android stores bond keys per-device, not per-app; our app inherits the existing bond the Linx app established
- **Live data is proprietary, history is standard** (confirmed on device 2026-12-03):
  - The Linx app gets live readings via **proprietary characteristics `F002`/`F003`** in the CGM service, every 60 s. Payloads look encrypted — do not try to decode. `F003` is sent by the sensor to every subscribed client, also when the Linx app isn't running (2026-12-21).
  - The CGM **never pushes `0x2AA7` on its own**. Subscribing to it alone yields nothing.
  - Standard SIG **RACP (`0x2A52`) works**: requesting records makes the CGM send them as `0x2AA7` notifications. This is how we get data.
  - The CGM stores **one record per minute for the whole session** (11 816 records at day 8).
  - Glucose values match the Linx app exactly.
- **Never make the link ourselves — only join the Linx app's link** (incident 2026-12-04): the sensor **stops advertising while any client is connected**, and the Linx app reconnects by **scanning** (30 s on / 2 s off, then a direct connect). After a radio drop (HCI reason `0x08`, supervision timeout — happens a few times a day) our pending `autoConnect` won the race and re-made the link; the Linx app then never saw the sensor and showed "signal lost" for 16 min while we kept reading. Stopping our app freed the sensor and the Linx app reconnected within 1 s. Fix: on link loss we close our GATT client (nothing pending) and wait; `ACTION_ACL_CONNECTED` for the sensor (= the Linx app made the link) ⇒ after 2 s join with `connectGatt(autoConnect=false)` (direct, attaches to the existing link in ~30 ms). We only connect while `getConnectedDevices(GATT)` lists the sensor. **The `ACTION_ACL_CONNECTED` receiver must be registered `RECEIVER_EXPORTED`** (found 2026-12-21): the broadcast comes from the Bluetooth process (uid 1002), and Android doesn't deliver it to `RECEIVER_NOT_EXPORTED` receivers — until then ours never got it and every rejoin came from the backoff fallback (15 s … 5 min). It's a protected broadcast, so exporting is safe. Trade-off: without the Linx app running we get no data — intended.
- **The Linx app can also leave without the link dropping** (incident 2026-12-21, 16:21): it closed its own GATT client (probably a restart of its service), our client kept the link up alone, and the Linx app scanned in vain for 20+ min while we kept reading. **`F003` is no sign of the Linx app:** with the Linx app force-stopped the sensor kept sending it every minute to our client (tested 2026-12-21), and Android shows no app another app's connections. Fix: **presence check every 10 min** (`CgmConnection.PRESENCE_CHECK_MS`, interval chosen by the user; run right after an RACP round ends — our timed poll starts ~0.4 s before the F003 tick, so the tick always finds a round running — also on a tick or the watchdog, never during a round): close our client, after 2 s `getConnectedDevices(GATT)` (per-app connections) still lists the sensor ⇒ the Linx app holds it ⇒ rejoin quietly (UI keeps showing Ready, setup logged to logcat only); not listed ⇒ the link is free, the sensor advertises again, wait for `ACTION_ACL_CONNECTED` like after a link loss. Worst case the Linx app is locked out ≤ ~10 min. Cost: one rejoin per 10 min (~1 s of GATT traffic over the existing link). Both outcomes verified on the phone 2026-12-21 (Linx app connected ⇒ quiet rejoin; force-stopped ⇒ released after 1.7 s the link dropped (L2CAP idle timeout), Linx app reconnected 6 s after its restart, we joined — via the fallback, which led to the receiver fix above).

### GATT table (as discovered)
| Service | Characteristics (props: R=read W=write WnR=write-no-resp N=notify I=indicate) |
|---|---|
| `1801` Generic Attribute | `2A05` [I], `2B2A` [R], `2B29` [R,W] |
| `1800` Generic Access | `2A00` [R], `2A01` [R] |
| `180A` Device Information | `2A29` [R], `2A24` [R], `2A25` [R], `2A28` [R] |
| `181E` Bond Management | `2AA4` [W], `2AA5` [R] |
| `181F` **CGM** | `2AA7` [N], `2AA8` [R], `2AA9` [R], `2AAA` [R,W], `2AAB` [R], `2A52` [W,I], `2AAC` [W,I], `F001` [W,N], `F002` [R,WnR,N], `F003` [N], `F005` [R] |
| `1d14d6ee-fd63-4fa1-bfa4-8f47b42119f0` (proprietary, likely DFU/config) | `f7bf3564-…` [R,W], `984227f3-…` [W,WnR] |

### Key UUIDs
| Name | UUID |
|---|---|
| CGM Service | `0000181f-0000-1000-8000-00805f9b34fb` |
| CGM Measurement (NOTIFY) | `00002aa7-0000-1000-8000-00805f9b34fb` |
| CGM Feature | `00002aa8-0000-1000-8000-00805f9b34fb` |
| CGM Status | `00002aa9-0000-1000-8000-00805f9b34fb` |
| CGM Session Start Time | `00002aaa-0000-1000-8000-00805f9b34fb` |
| CGM Specific Ops Control Point (WRITE) — **do not write** | `00002aac-0000-1000-8000-00805f9b34fb` |
| Record Access Control Point (WRITE/INDICATE) | `00002a52-0000-1000-8000-00805f9b34fb` |
| CCCD Descriptor | `00002902-0000-1000-8000-00805f9b34fb` |

### BLE chipin
Nordic Semiconductor (company ID `0x0059`) — BLE 4.1

## Protocol Reference (decoded)
All multi-byte integers are **little-endian**. Every record/characteristic ends with a **2-byte E2E-CRC: CRC-16/CCITT-FALSE** (poly `0x1021`, init `0xFFFF`, no reflection, no xorout), over all preceding bytes.

### CGM Measurement `0x2AA7` — 10 bytes per record, up to 16 records per notification
Example: `0A A0 52 00 01 2E 00 00 EA 75`

| Offset | Bytes | Field | Example |
|---|---|---|---|
| 0 | `0A` | Record size (10) | |
| 1 | `A0` | Flags: `0x80` status octet present, `0x20` warning octet present. No trend (`0x01`) or quality (`0x02`) fields. | |
| 2–3 | `52 00` | Glucose, **IEEE-11073 SFLOAT** (4-bit exp, 12-bit mantissa), **mg/dL** | 82 mg/dL = 4.6 mmol/L |
| 4–5 | `01 2E` | **Time offset: minutes since session start** | 11 777 |
| 6 | `00` | Sensor status annunciation — status octet | |
| 7 | `00` | Sensor status annunciation — warning octet | |
| 8–9 | `EA 75` | E2E-CRC | `0x75EA` ✓ |

**No trend field** → trend is computed client-side (`Trend.kt`: least-squares slope over last 15 min, ≥ 5 points else "?"; thresholds 0.056 / 0.11 / 0.17 mmol/L/min ≈ 1/2/3 mg/dL/min — the standard CGM/Dexcom steps, kept on purpose, user 2026-12-05). In the app the arrow is drawn as a vector (`ui/TrendArrow.kt`, 44 dp, centred next to the value) because Unicode arrows differ in size/baseline per font; the notification still uses the Unicode arrow.

### Session Start Time `0x2AAA`
`EA 07 0B 19 12 07 26 04 00 + CRC` → year 2026 (u16), month 11, day 25, 18:07:38, **time zone `04`** (signed, ×15 min = UTC+1), **DST `00`** (0=std, 2=+0.5h, 4=+1h, 8=+2h).
**Reading wall-clock time = session start + time offset minutes.**

**New sensor, before its session is started (seen 2026-12-10):** `0x2AAA` reads `00 00 00 00 00 00 00 00 00 72 18` — all zeros with a valid CRC — until the Linx app starts the session; run time and status are unset too. Parsing it as a date crashed the app ("MonthOfYear 0", crash loop until the start). Now `CgmParser.isSessionStartUnset` (year or month 0) ⇒ `parseSessionStart` returns null (also for any impossible date), the connection goes to **`BleState.SensorNotStarted`** (joined, no RACP, re-reads 2AAA/2AAB/2AA9 every 30 s, `START_CHECK_MS`) and switches to Ready as soon as a real start appears. Every sensor read/notification is parsed inside a try/catch in `CgmConnection` — sensor bytes must never crash the app.
**Warm-up:** right after the start (`EA 07 0C 0A 13 10 2C 04 00 40 6D` = 2026-12-10 19:16:44 UTC+1, run time 360 h) the time offset in `0x2AA9` counts up from 0, cal/temp octet `0x02` ("calibration not allowed"), and RACP `≥ 0` answers `06 00 01 06` (no records). `SensorPhase.isWarmingUp` (pure: Ready, session started ≤ 6 h ago, no stored reading since the start) ⇒ "Sensor warming up — first reading around HH:mm (in N min)" (after that "Warm-up finished at HH:mm, waiting for the first reading" — normally for a minute at most) on the Glucose tab, in Settings › Sensor (amber dot) and in the notification. **Warm-up = 1 hour** (the Linx app says so, user 2026-12-10; `SensorPhase.WARM_UP_MS`). **Polling during warm-up (2026-12-10):** `CgmPoller` sends no RACP request (and ignores F003 ticks and the watchdog's poll) while the session has no record and is < 1 h old — the first request is at start + 1 h + 5 s; after that, until the first record, once a minute instead of every 15 s. (At first it looked as if the real sensor's first record came later than 1 h — that was the "≥ 0" quirk above; it had real values from minute 60.) A run time of **0 h** (`0x2AAB` before the start) is ignored — it would otherwise make the session look ended at its start.

### CGM Status `0x2AA9`
`28 2E 00 00 00 + CRC` → current time offset u16 (11 816 min), then status/cal-temp/warning octets.

### CGM Session Run Time `0x2AAB`
u16 hours + CRC → **360 h (15-day sensor)**. Session end = start + run time.

### Sensor Status Annunciation (3 octets: in records when flags `0x80/0x40/0x20` set, and in `0x2AA9`)
| Octet | Bits 0→7 |
|---|---|
| Status | session stopped, device battery low, sensor type incorrect, sensor malfunction, device-specific alert, general device fault |
| Cal/Temp | time sync required, calibration not allowed, calibration recommended, calibration required, temp too high, temp too low, calibration pending |
| Warning | below patient low, above patient high, below hypo, above hyper, rate of decrease exceeded, rate of increase exceeded, below measurable range, above measurable range |

"Severe" (value greyed out in UI): session stopped, sensor type incorrect, sensor malfunction, general device fault. Decoded in `SensorStatus` (`CgmParser.kt`).

### CGM Feature `0x2AA8`
`41 91 01 59 + CRC` → feature bits `0x019141` (incl. bit 12 E2E-CRC supported); type/location `0x59` = interstitial fluid (type 9), subcutaneous tissue (location 5).

### RACP `0x2A52` (enable **indications** on its CCCD first)
| Request | Bytes | Response |
|---|---|---|
| Count all records | `04 01` | `05 00 <u16 count>` |
| Report all records | `01 01` | records via `0x2AA7`, then `06 00 01 01` |
| **Report records ≥ time offset** (used for polling) | `01 03 01 <u16 offset>` | records via `0x2AA7`, then `06 00 01 01` (success) or `06 00 01 06` (no records) |

**⚠ Never ask "≥ 0" (found 2026-12-10, new sensor):** records start at offset **1**, and the sensor answers `01 03 01 00 00` with `06 00 01 06` "no records" **even when it holds records** — `04 01` said 104, `01 01` and `01 03 01 01 00` returned them. We asked "≥ 0" during the new sensor's first 45 min after its warm-up and got nothing, while the Linx app already showed values ⇒ `Backfill.MIN_OFFSET = 1` (every request ≥ 1); the mock sensor answers "≥ 0" the same way and starts its records at 1. (The old sensor was never asked from 0.)
**Warm-up records:** the sensor stores a record every minute from offset 1, but minutes **1–59 carry glucose `FF 07`** (SFLOAT NaN, status/warning 0, valid CRC) — the parser drops them (logged as "unparsed"); real values from **minute 60** (= the 1-hour warm-up).

Response `06 00 <req op> <code>`: 01 success, 02 op not supported, 03 invalid operator, 04 operator not supported, 05 invalid operand, 06 no records, 08 procedure not completed. A write failure with GATT status `0xFE` means "procedure already in progress" (e.g. the Linx app is using RACP) — retry after a few seconds.

### How the app reads data
1. Join the Linx app's link (direct connect, only while the link is up — see "Never make the link ourselves") → discover services.
2. Read `2AAA` (session start), `2AAB` (run time) and `2AA9` (current offset + status).
3. Enable notifications on `2AA7`, indications on `2A52`.
4. First poll: RACP `≥ currentOffset − 179` (backfill 3 h). Then each poll: read `2AA9`, RACP `≥ lastOffset + 1`.
5. **Adaptive timing:** records are stamped at session start + N min, i.e. always at the same second of the minute (`:38` for the current sensor). Next poll = next record's due time + 5 s (clamped 3–60 s); if a poll returned nothing, retry in 15 s. Latency ≈ 5 s after the CGM stores the record. A 60 s watchdog keeps polling alive if a round never completes.
6. Records CRC-checked and stored in Room keyed by (session start, time offset) — dedup by primary key (M8).

## Secrets handling
- **No backup:** `allowBackup="false"` and `data_extraction_rules.xml` / `backup_rules.xml` exclude all domains (cloud backup and device-to-device transfer). The DB holds health data, DataStore the sensor MAC and the upload settings (from M12a the InfluxDB write token).
- Device MAC address lives in `local.properties` (git-ignored)
- Injected into code via `BuildConfig.LINX_DEVICE_MAC` (defined in `app/build.gradle.kts`)
- `local.properties.example` is committed as a template for teammates
- **Never hardcode the MAC in source files**

## Development workflow
(Added 2026-12-10 with M19/M20; the watch parts apply once M20 exists.)
- **Primary:** the real phone and the real Galaxy Watch 4 over **wireless debugging**, with the real Linx CGM (`realDebug`). Pair once per device: Developer options › Wireless debugging › "Pair device with pairing code" ⇒ `adb pair <ip>:<pair-port>`, then `adb connect <ip>:<port>` (Galaxy Watch: Developer options › ADB debugging + Wireless debugging, same steps). With phone + watch (+ emulators) attached, **always pass `-s <serial>`** (`adb devices -l` to list) — otherwise adb refuses or picks the wrong one.
- **Repeatable testing:** emulators with the **mock flavor** (M19) — a phone emulator paired with a Wear OS emulator through Android Studio's pairing assistant (Device Manager › pair Wear OS) for the watch pipeline and the scenarios. Never use the mock flavor to judge BLE behaviour.
- **Picking the flavor (M19):** Android Studio › Build Variants `realDebug` (the phone with the real sensor) / `mockDebug`, or `./gradlew :app:installRealDebug` / `:app:installMockDebug` (both can be installed at once — the mock is `com.example.linxlogger.mock`, "LinxLogger Mock", own database and settings). With phone and emulator attached use `ANDROID_SERIAL=emulator-5554 ./gradlew :app:installMockDebug` (or `adb -s … install`). Emulator: `~/Library/Android/sdk/emulator/emulator -avd Pixel_3a_API_34` (API 34); the mock runs with the emulator's Bluetooth off (`adb shell cmd bluetooth_manager disable`).
- **Running a scenario (mock build):** Settings › **Mock data** → pick a scenario, a speed (**Live** = 24 h history at once, the app fetches the last 3 h like a first connect, then 1 reading/min; **×10 / ×60 / ×360** = replays the last 24 h at that speed — ×60 ≈ 1 reading per second, 24 min — then live), a seed (same seed ⇒ same values), "Delete all stored readings first" (on by default) → **Start as a new sensor** (a new simulated sensor `LinX-MOCKnn` with a new MAC — the app switches to it like at a real sensor change). The scenario keeps running across app restarts (stored in SharedPreferences `mock_sensor`, the clock does the rest). **Inject a reading:** slider 2.2–22.2 mmol/L + optional "sensor malfunction" ⇒ replaces the next stored record (≤ 1 min live). What to look for per scenario: *Normal day* — smooth line, no gaps, averages/TIR once 70 % of the day is there; *Fast rise and fall* — ⇈/⇊ arrows and a red/orange 15-min change every 2 h; *Lows and highs* — every card colour, urgent low alarm at 2.6 (on by default), low/high alarms if enabled; *Gaps* — "20 min missing" rows and the grey card every 2 h, then (cycle minute 80–91) "Sensor out of reach", reconnect and "Back online after N min — M reading(s) backfilled"; *Duplicates* — nothing doubled in the list; *Broken records* — "✗ 2AA7: N record(s) failed CRC, dropped" in the event log; *Sensor error* — greyed value and no alarms for 10 min every hour, "battery low" in the status; *Session ends / stopped* — after 30 min "Sensor session ended" (M17 pause can be tried with 1 day).
- **Sensor diagnostics (debug builds, 2026-12-10):** `adb shell am broadcast -a com.example.linxlogger.DIAGNOSE -n com.example.linxlogger/.DiagnoseReceiver` ⇒ RACP "count all" (`04 01`) then "report all" (`01 01`); `--ei from N` ⇒ one "records ≥ N" request. Read-only report requests like the normal poll; results in the event log / logcat (`Diagnose …`), records are stored as usual. Receiver only in `src/debug/` (exported, protected by `android.permission.DUMP` = shell/system only); not in release builds.
- **Watch checks without waiting:** the phone's debug action "Push test reading to watch" (M20a) sends a reading immediately. **Old/missing-value states on the face** (debug watch build): `adb -s <watch> shell am broadcast -a com.example.linxlogger.wear.FACE_STATE -n com.example.linxlogger/com.example.linxlogger.wear.FaceStateTestReceiver --ei age <min> --ei status <WatchStatus code> [--ei at <min from now>]` (1 sensor lost, 2 BT off, 3 stopped, 5 ended, 6 warming up, 7 not started); `--ef mmol <v> --ef delta <d>` fakes the value / change (colour bands, pointer); the phone's next reading (≤ 1 min) replaces it.
- **Galaxy face runtime trap (2026-12-17):** a slot whose data moves its `<Condition>` to another branch can stop drawing that Condition for good (blank until the face is reinstalled) — seen for "no data" → value and for the value going green → yellow (9.2, evening). **The face uses no `<Condition>` at all:** `make_watchface.py`'s `condition()` draws every case in a `Group` whose alpha is an expression (`255 · clamp(…)` = 1 for the first true case, else 0). Besides that, The watch app therefore never sends "no data" once it has shown a value (gauges keep the last value, unavailable = `--` inside the normal range, a message without a reading keeps the last one), and the face's old-value display is a picture (`StatusComplication`). Keep it that way.
- **Watch face (M20d):** `python3 watchface/make_watchface.py` → `./gradlew :watchface:assembleDebug` → `adb -s <watch> install -r watchface/build/outputs/apk/debug/watchface-debug.apk`; make it the active face with `adb -s <watch> shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE --es operation set-watchface --es watchFaceId com.example.linxlogger.watchface`; screenshot with `adb -s <watch> exec-out screencap -p > face.png`. The watch keeps a face's slot choices across updates — after changing a slot's type or default, **uninstall the face first** or the old choice (e.g. empty) stays. Check the XML against Google's schema (`wff-xsd.zip` from github.com/google/watchface releases) with `xmllint`; the XSDs are 1.1, so for `xmllint` turn `xs:all` into a repeatable `xs:choice`, drop the self-include in `hsbFilterElement.xsd` and the `\:` escapes in `timeText.xsd`.


## Detailed docs (read when the task needs them)
| File | Contents |
|---|---|
| [docs/milestones.md](docs/milestones.md) | Every milestone in full: what was built, decisions with dates, findings, open questions, plans (M12b NAS steps, M17, M18, M20 watch) |
| [docs/project-structure.md](docs/project-structure.md) | Annotated file tree — what each file does. Update it when files are added or change role |
| [docs/server.md](docs/server.md) | InfluxDB + Grafana server: decisions, infrastructure, `server/influx/` files, disaster recovery |
| [docs/testing.md](docs/testing.md) | Testing track T1–T6 and the **test log** — add every device test run there |
| [docs/ui-design.md](docs/ui-design.md) | Colour scheme, range bands, app and notification icon decisions |

When a milestone's state changes, update its section in `docs/milestones.md` **and** its line in the roadmap below.

## Project layout (short)
- `app/` — phone app. `src/main/java/com/example/linxlogger/`: `ble/` (pure connection/poller/parser + `android/` facades), `data/` (Room v7: readings, aggregates, notes; retention), `notes/` (NotesRepository, NoteCategory), `device/` (sensor selection, pause), `upload/` (InfluxDB uploader, SyncWorker), `alarm/`, `stats/` (pure TIR/AGP/variability/averages), `service/` (foreground service, notification, watchdog), `watch/` (Data Layer sender), `ui/` (Compose screens). Flavors: `src/real/`, `src/mock/` (simulated CGM, M19), `src/debug/` (adb receivers). Tests: `src/test/`, `src/testMock/`, `src/androidTest/`.
- `wear/` — watch app: complication data sources + Data Layer listener, no screen.
- `watchface/` — M20d watch face, Watch Face Format (XML only, own package `com.example.linxlogger.watchface`). **Edit `make_watchface.py`, not `res/raw/watchface.xml`** (generated).
- `server/influx/` — InfluxDB + Grafana setup (`setup.sh`, dashboard generator, backup, `update.sh`, `count.sh`); `server/dev/` — local-only fake data.
- Details per file: [docs/project-structure.md](docs/project-structure.md).

## Server (short)
The app writes line protocol straight to the user's **existing InfluxDB 2.8 + Grafana 10.0.3 on a Synology NAS** (no new containers); remote access via **Tailscale** (phone uses the NAS's tailnet IP, no `tailscale serve`/`funnel`). Nightscout/MongoDB were removed 2026-12-07 — never bring them back. On the NAS: Grafana via its HTTP API (`GRAFANA_MODE=api`), admin token never stored (prompted), **never `influx restore --full`**, never restart the NAS containers for a test, never point the mock build at the NAS. Tailnet IPs/names, tokens and real user names stay out of the repo (it's public). Details: [docs/server.md](docs/server.md), M12a/M12b/M13 in [docs/milestones.md](docs/milestones.md).
**Notes (2026-12-17, phone part):** measurement `note`, tags `user`, `id` (the phone's note id), fields `text` (newlines as the two characters `\n`, CR dropped), `deleted=false`, `category` (a `NoteCategory` key: `bg_check` `meal` `exercise` `alcohol` `sensor` `other`, empty = none — never rename a key) and `bg_mgdl` (meter value of a BG check, 0 = none) — **both always written** (since 2026-12-17), because a rewrite of the same point merges fields and an omitted field would keep its old value, time = the note's time (ms). An edit rewrites the same point; a moved or deleted note gets a tombstone `note,user=U,id=N deleted=true <old time>` — Grafana must keep only the latest per (id, time) and drop `deleted=true`. Synced after the readings in `SyncWorker` (`NoteSync`), a new upload target re-sends all notes. Grafana (built 2026-12-17, `make_dashboard.py`): **Notes** annotation on the glucose graph (mauve), a **notes strip** under it (state timeline: each note's text in a box until the next note, max 3 h; only notes in the time range; box ends = empty-text rows, because null rows crash InfluxDB 2.8's `union`; graph `axisWidth` 54 so both time axes line up) + a **Notes** table right under it (time, sensor reading of the same minute, meter value, category name, text; graph marks show "BG check 9.4 mmol/L · text" like the phone, the strip puts the category in front: "Meal · Pizza") — pivot per (id, time), drop `deleted=true`, `\n` → " / ".

## Roadmap
Execution order: M11 → M14 → M15 → M12a → M19 → M12b → M13 → M20a → M20b → M20c → (M20d) → M16. **Start a milestone only when the user explicitly asks for it.** Full write-ups: [docs/milestones.md](docs/milestones.md).

| # | Milestone | Status |
|---|---|---|
| M1–M3 | Raw BLE reader, protocol decoding, parsing + display | ✅ |
| M4 | Scanner + device persistence | sensor change verified 2026-12-10; reconnect after walking out of range not yet |
| M5 | Reliability & reconnection (join-only, backoff, session end) | implemented; link loss / BT toggle not verified |
| M6 | Foreground service + ongoing notification | ✅ |
| M7 | Power optimisation (allowlist, Doze-safe watchdog) | ✅ |
| M8 | Room database, resume from stored offset | ✅ |
| M9 | Retention: 90 d raw → hourly forever (DB v5) | implemented; first real roll-up ~March 2027 |
| M10a | Nightscout server | removed 2026-12-07 |
| M10b | Upload engine (queue, worker, status) | ✅ (InfluxDB backend in M12a) |
| M11 | Low/high alarms (urgent low on by default) | implemented; no real/provoked alarm tested yet |
| M14 | Code refactor (pure BLE logic, AppContainer) | ✅ |
| M15 | UI review & refactor | ✅ 2026-12-07 |
| M12a | InfluxDB uploader + local stack + `setup.sh` + dashboard | ✅ 2026-12-07 |
| M19 | Mock flavor + scenarios | ✅ 2026-12-10 |
| M12b | Deploy to the NAS | steps 0–8 done; next step 9 (Wi-Fi-off catch-up), then reboot, scheduled backup, DR drill |
| M13 | Tailscale remote access | set up, app uploads via tailnet; remaining: verify on mobile data, Tailscale off/on |
| M20a | Watch complications (Galaxy Watch 4) | minimal + 5 more complications + sparkline implemented 2026-12-11, value shows on the watch; open checks in milestones.md |
| M20b | Watch alerts (forwarded phone alarms, then watch-only thresholds) | M20b-1 built 2026-12-12 (alerts via the watch app, test alert ✅ on the watch; real alarm/snooze not checked); M20b-2 planned |
| M20c | Watch tile | planned |
| M20d | Own watch face (design H: graph with the value over it, change-bar arc on the left, big clock, shoe steps) | built 2026-12-12, design H 2026-12-17 (`watchface/`, Watch Face Format), live data on the watch; ambient look and `--` states not checked yet |
| M17 | Long pause without a sensor | implemented; pause/resume not verified on device |
| M18 | Daily export InfluxDB → Google Sheets | planned, open points listed |
| M16 | CSV export, mg/dL toggle | lowest priority |
| M21 | Intensive testing — every open test (alarms + watch alerts, link, watch display, server, sensor end/pause, emulator, automated) | planned 2026-12-12, checklist in [docs/testing.md](docs/testing.md) |
| M22 | Summary on demand + food responses (Hungarian Summary focused on relationships; meal notes parsed for amounts; `meals.db` kept beyond 90 days; Stats › Ételek; "Analyse with Claude"; no API, no InfluxDB change) | first version 2026-12-30; revised scope 2026-12-31 in progress, see milestones.md |
| T | Testing track | see [docs/testing.md](docs/testing.md) |

## Current Status (2026-12-11)
Phone app running on the real sensor (new sensor since 2026-12-10), uploading to the NAS over Tailscale. Work in progress: M20a watch complications (uncommitted at the time of writing), M12b steps 9–13, M13 mobile-data check.
