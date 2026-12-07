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
- **Colours: fixed dark "Muted Wine" scheme** (`ui/theme/Color.kt`, chosen 2026-12-04 from 4 mock-ups): title bar `#5E1A2C` with the drop icon (`LinxTopBar`), background `#121013`, cards `#252126`, mauve accent `#D7B4C4`, pastel coral `#E2A6A6` for warnings/Disconnect, pastel amber `#E3C9A0` for in-progress, target band `#A9C4B0` (14 % for 3.9–7.8, 7 % for 7.8–10.0). Always dark, no dynamic (wallpaper) colour. Use theme colours (`MaterialTheme.colorScheme.*`) or the named constants — no ad-hoc hex values in screens.
- **App icon** (2026-12-05): adaptive icon only (`mipmap-anydpi/ic_launcher*.xml`, minSdk 26 ⇒ no bitmap fallbacks) — background `drawable/ic_launcher_background.xml` red-burgundy with a soft radial light (`#B0283F` → `#8C1A30` → `#661222`, redder since 2026-12-06), foreground `ic_launcher_foreground.xml` = the `ic_stat_glucose` drop scaled ×2.3 into the safe zone in `#F1E2E6` with shadow + highlight, `ic_launcher_monochrome.xml` for themed icons. **Notification icon (2026-12-06):** the icon is set only on `MainActivity` (home screen), **not on `<application>`** — then Samsung shows the notification's small icon (`ic_stat_glucose`, white drop, like the title bar) on a tile tinted with the card colour instead of the red launcher tile (user's choice). Rejected: a transparent adaptive background (black tile), a plain drawable (white tile), `setLargeIcon` (second drop inside the custom view).
- **Measurement card colour by range** (`GlucoseRange`, chosen 2026-12-04, **six bands since 2026-12-05** — the old 3.9–10.0 green split at 7.8, the "time in tight range" typical without diabetes): < 3.0 blue `#7F91B6` · 3.0–< 3.9 turquoise `#77A5A1` · 3.9–7.8 green `#669664` · > 7.8–10.0 yellow `#B5A671` · > 10.0–13.0 red `#B57B7C` (pastel family, 74 % over the card) with dark text `#1E1A1C` · **> 13.0 alarming red `#E0353F` with white text** (`OnRangeAlarming`, `onRangeColor()`). **Grey `#736C74` + light text** when the reading is > 5 min old or the sensor reports a severe fault. Classified on the **displayed** value (1 decimal) so colour and number always agree. **The top bar uses the same colour on all tabs** (`MeasurementStyle`, computed once in `MainScreen`, re-evaluated every 15 s; 600 ms fade); burgundy `#5E1A2C` only without a reading and on the picker. `LinxTopBar` switches the status-bar icons to dark when its text colour is dark. **Chart line** uses the same six hues at full strength (`Line*` constants: `#9EB8E8` `#94D3CC` `#7DBF7A` `#E8D58C` `#E89A9A` `#FF4D55`); `ChartMath.rangeRuns` splits the line at interpolated boundary points (raw thresholds 2.95 / 3.85 / 7.85 / 10.05 / 13.05 = the displayed-value bands). Target shading: 3.9–7.8 at 14 %, 7.8–10.0 at 7 %. Alarm thresholds are separate (`AlarmType` defaults: urgent low 3.0, low 3.9, high 13.0). **The ongoing notification uses the same colour too** (changed 2026-12-05, was fixed `#800020`): range colour / stale-or-fault grey with the same dark/light text, burgundy `#800020` only without a reading (`NotificationContent.range`/`grey`, `GlucoseService.colours`).
- **Never write to the CGM Specific Ops Control Point (`0x2AAC`)** — start/stop session commands would disrupt the Linx app's sensor session. Reads, CCCD writes and RACP *report* requests are safe.
- Unit tests for protocol code use real captured bytes (`app/src/test/.../CgmParserTest.kt`). Run with `./gradlew :app:testDebugUnitTest`.
- adb is at `~/Library/Android/sdk/platform-tools/adb` (not on PATH). Test phone: Samsung; its USB connection drops occasionally — check `adb devices` before installing (an `adb` command without a device blocks on "waiting for device"). The user often handles the phone while tests run; avoid automated taps unless needed, and `adb shell input tap` can double-fire.

## BLE Research Findings
- **Parallel BLE connection confirmed** — both the Linx app and our app connect simultaneously; Android multiplexes both GATT clients over one link
- **Bonding required** — the CGM disconnects unknown clients immediately; it only accepts bonded devices
- **Bond is system-wide** — Android stores bond keys per-device, not per-app; our app inherits the existing bond the Linx app established
- **Live data is proprietary, history is standard** (confirmed on device 2026-12-03):
  - The Linx app gets live readings via **proprietary characteristics `F002`/`F003`** in the CGM service, every 60 s. Payloads look encrypted — do not try to decode.
  - The CGM **never pushes `0x2AA7` on its own**. Subscribing to it alone yields nothing.
  - Standard SIG **RACP (`0x2A52`) works**: requesting records makes the CGM send them as `0x2AA7` notifications. This is how we get data.
  - The CGM stores **one record per minute for the whole session** (11 816 records at day 8).
  - Glucose values match the Linx app exactly.
- **Never make the link ourselves — only join the Linx app's link** (incident 2026-12-04): the sensor **stops advertising while any client is connected**, and the Linx app reconnects by **scanning** (30 s on / 2 s off, then a direct connect). After a radio drop (HCI reason `0x08`, supervision timeout — happens a few times a day) our pending `autoConnect` won the race and re-made the link; the Linx app then never saw the sensor and showed "signal lost" for 16 min while we kept reading. Stopping our app freed the sensor and the Linx app reconnected within 1 s. Fix: on link loss we close our GATT client (nothing pending) and wait; `ACTION_ACL_CONNECTED` for the sensor (= the Linx app made the link) ⇒ after 2 s join with `connectGatt(autoConnect=false)` (direct, attaches to the existing link in ~30 ms). We only connect while `getConnectedDevices(GATT)` lists the sensor. Trade-off: without the Linx app running we get no data — intended.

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

**No trend field** → trend is computed client-side (`Trend.kt`: least-squares slope over last 15 min, ≥ 5 points else "?"; thresholds 0.056 / 0.11 / 0.17 mmol/L/min ≈ 1/2/3 mg/dL/min — the standard CGM/Dexcom/Nightscout steps, kept on purpose, user 2026-12-05). In the app the arrow is drawn as a vector (`ui/TrendArrow.kt`, 44 dp, centred next to the value) because Unicode arrows differ in size/baseline per font; the notification still uses the Unicode arrow.

### Session Start Time `0x2AAA`
`EA 07 0B 19 12 07 26 04 00 + CRC` → year 2026 (u16), month 11, day 25, 18:07:38, **time zone `04`** (signed, ×15 min = UTC+1), **DST `00`** (0=std, 2=+0.5h, 4=+1h, 8=+2h).
**Reading wall-clock time = session start + time offset minutes.**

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

Response `06 00 <req op> <code>`: 01 success, 02 op not supported, 03 invalid operator, 04 operator not supported, 05 invalid operand, 06 no records, 08 procedure not completed. A write failure with GATT status `0xFE` means "procedure already in progress" (e.g. the Linx app is using RACP) — retry after a few seconds.

### How the app reads data
1. Join the Linx app's link (direct connect, only while the link is up — see "Never make the link ourselves") → discover services.
2. Read `2AAA` (session start), `2AAB` (run time) and `2AA9` (current offset + status).
3. Enable notifications on `2AA7`, indications on `2A52`.
4. First poll: RACP `≥ currentOffset − 179` (backfill 3 h). Then each poll: read `2AA9`, RACP `≥ lastOffset + 1`.
5. **Adaptive timing:** records are stamped at session start + N min, i.e. always at the same second of the minute (`:38` for the current sensor). Next poll = next record's due time + 5 s (clamped 3–60 s); if a poll returned nothing, retry in 15 s. Latency ≈ 5 s after the CGM stores the record. A 60 s watchdog keeps polling alive if a round never completes.
6. Records CRC-checked and stored in Room keyed by (session start, time offset) — dedup by primary key (M8).

## Secrets handling
- **No backup:** `allowBackup="false"` and `data_extraction_rules.xml` / `backup_rules.xml` exclude all domains (cloud backup and device-to-device transfer). The DB holds health data, DataStore the sensor MAC (and from M9 the Nightscout secret).
- Device MAC address lives in `local.properties` (git-ignored)
- Injected into code via `BuildConfig.LINX_DEVICE_MAC` (defined in `app/build.gradle.kts`)
- `local.properties.example` is committed as a template for teammates
- **Never hardcode the MAC in source files**

## Project Structure
```
LinxLogger/
├── README.md                      # user-facing feature list — keep current
├── server/                        # home server (M10a): Nightscout per user in Docker
│   ├── docker-compose.yml         # mongo:4.4 + nightscout 15.0.9 per user
│   ├── .env.example               # template; real .env is git-ignored (secrets)
│   ├── smoke-test.sh              # server test without the app (status, upload, dedup, 401, separation)
│   ├── seed.sh                    # synthetic readings for a user (and --delete)
│   └── README.md                  # start/stop, add a user, test, backup
├── local.properties.example       # committed template
├── local.properties               # git-ignored, contains real MAC
├── build.gradle.kts               # root, plugin declarations only
├── app/
│   ├── build.gradle.kts           # app config + BuildConfig injection
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml    # BLE permissions
│       │   └── java/com/example/linxlogger/
│       │       ├── LinxApp.kt         # Application; holds the AppContainer
│       │       ├── AppContainer.kt    # M14 step 4: builds everything once (database, stores, BleManager, SensorController, UploadRepository, GlucoseAlarms), all lazy; `Context.container` for Android entry points (activities, services, receivers, workers)
│       │       ├── SensorController.kt # process-wide owner: BLE, device selection, sensor-change watch
│       │       ├── MainActivity.kt    # permissions (BT + notifications), setContent
│       │       ├── MainViewModel.kt   # thin UI layer over SensorController; one state per tab (glucoseUi / statsUi / settingsUi)
│       │       ├── ble/
│       │       │   ├── BleConstants.kt    # all UUIDs as constants
│       │       │   ├── BleManager.kt      # thin Android facade (M14): wires the Android implementations into CgmConnection/CgmPoller; public API for SensorController
│       │       │   ├── CgmConnection.kt   # pure: join-only connection, setup (reads, CCCDs), backoff, 133 retry, Bluetooth off/on, session end; GattEvents + BluetoothEnvironment.Listener
│       │       │   ├── CgmPoller.kt       # pure: RACP polling on the record clock / F003 tick, resume offset + DB lookup, watchdog, wake lock, record sink
│       │       │   ├── SessionTracker.kt  # session start / run time / status / current offset → SessionInfo flow, end check
│       │       │   ├── Platform.kt        # interfaces: Scheduler, WakeLock, BluetoothEnvironment, GattClient, GattEvents (fakes in CgmConnectionTest)
│       │       │   ├── android/           # AndroidScheduler (main Handler), AndroidWakeLock, AndroidBluetooth (env + GattClient: op queue, callbacks hopped to main; F003 wake lock taken on the binder thread)
│       │       │   ├── GattOpQueue.kt     # one outstanding GATT op at a time (generic, tested)
│       │       │   ├── Racp.kt            # pure: RACP request bytes, response code, log text (tested)
│       │       │   ├── BleModels.kt       # BleState, GlucoseReading, SessionInfo
│       │       │   ├── EventLog.kt        # on-screen event log (last 300) + logcat
│       │       │   ├── CgmParser.kt       # pure Kotlin: 2AA7/2AAA/2AA9/2AAB parsing, SFLOAT, CRC, status bits, gaps
│       │       │   ├── Reliability.kt     # pure: ReconnectBackoff, LinkDiagnosis (temporary loss vs session over)
│       │       │   ├── Backfill.kt        # pure: RACP start offset (resume / initial 3 h / 24 h cap)
│       │       │   └── Trend.kt           # trend arrow from recent readings
│       │       ├── data/
│       │       │   ├── AppDatabase.kt     # Room DB v5 (singleton, MIGRATION_1_2 … _4_5), schemas exported to app/schemas/
│       │       │   ├── ReadingEntity.kt   # readings table, PK (session start, time offset)
│       │       │   ├── ReadingDao.kt      # insert-ignore, observe session, max offset
│       │       │   ├── Retention.kt       # pure: 90 d raw → hourly forever (no daily since v5), aggregation + `TirCounts` (M9, revised 2026-12-06)
│       │       │   ├── AggregateEntities.kt # readings_hourly (+ sumSqMgdl since v4, 5 TIR band counts since v5)
│       │       │   ├── RetentionDao.kt    # per-hour roll-up transactions, tier counts, moments
│       │       │   ├── RetentionJob.kt    # applies the rules hour by hour (idempotent)
│       │       │   └── RetentionWorker.kt # WorkManager: daily + on process start
│       │       ├── device/
│       │       │   ├── DeviceScanner.kt   # bonded + connected + scan → candidates
│       │       │   ├── DeviceSelection.kt # pure auto-selection logic (unit-tested)
│       │   ├── IdlePolicy.kt      # M17 pure: last seen, when to pause (N days without a sensor), which sensor resumes
│       │       │   └── DeviceStore.kt     # DataStore: chosen sensor, session end, monitoring flag, M17 pausedSince + pauseAfterDays
│       │       ├── upload/            # M10b: UploadConfig/Settings, UploadStore, Nightscout (pure), NightscoutUploader,
│       │       │                      #        UploadBatch (pure), SyncWorker, SyncStatus(Text), UploadRepository
│       │       ├── alarm/             # M11: AlarmEvaluator (pure) + AlarmText, AlarmSettingsStore, AlarmNotifier (channels),
│       │       │                      #      GlucoseAlarms (runner), AlarmActionReceiver (snooze), AlarmActivity (full screen)
│       │       ├── stats/
│       │       │   ├── DailyTir.kt        # pure: TIR per period (7/14/30/90 calendar days incl. today) + per local day, five `TirBand`s on the displayed value, coverage, severe excluded (`TirPeriod`, `DayTir`)
│       │       │   ├── TimeInRange.kt     # pure: 24 h low / mid / mid-high / high shares + bar layout
│       │       │   ├── Variability.kt     # pure: Moments (n, Σ, Σ²), SD/CV/GMI per period (7/14/30/90 d, ≥ 70 %), this vs previous 7 days, daily + rolling-7 CV trend (DST days), CvBand traffic light
│       │       │   ├── Agp.kt             # pure: 96 local 15-min slots, 5/25/50/75/95th percentiles (≥ 5 readings, circular ±30 min smoothing), TirBand (5 consensus bands on the displayed value), covered days, mean/CV/GMI
│       │       │   ├── SensorTimeLeft.kt  # pure: one-line time left on the glucose card (≥ 24 h "N days left" rounded UP like the Linx app — 3 d 21 h = 4 days, < 24 h "N hrs left" / < 1 h "N min left" = urgent → bold, "Sensor ended"); from `SessionInfo.endsAtMillis`, 30 s ticker in `GlucoseCard`
│       │       │   ├── GlucoseDelta.kt    # pure: 15-min change = displayed latest − displayed reading closest to 15 min earlier (13–17 min), null if missing/severe; DeltaBand (user spec: stable ±0.5, changing ≤ +1.5 / ≥ −1.0, fast ≤ +2.5 / ≥ −1.5, very fast beyond; boundary → calmer band, compared in tenths)
│       │       │   └── Averages.kt        # pure: 24 h / overnight mean, ≥ 70 % coverage, severe excluded, last completed 03–07 window (DST-safe)
│       │       ├── power/
│       │       │   ├── PowerAdvice.kt         # pure: vendor detection + steps
│       │       │   └── PowerSettings.kt       # status + intents to fix it
│       │       ├── service/
│       │       │   ├── GlucoseService.kt      # foreground service + ongoing notification
│       │       │   ├── WatchdogAlarm.kt       # Doze-safe 5-min watchdog alarm + receiver
│       │       │   ├── NotificationContent.kt # pure notification text builder (+ 15-min change)
│       │       │   ├── ChangeBarBitmap.kt     # change bar drawn as a bitmap for the notification
│       │       │   ├── NotificationBitmaps.kt # expanded view (2026-12-06): last-3 h chart as a bitmap (≤ 2×, RGB_565, corners in the notification colour — bigContentView ≈ 240 KB through Binder; keep it small); width estimated from the screen, ImageView fitXY
│       │       │   └── BootReceiver.kt        # restart after boot / app update
│       │       └── ui/
│       │           ├── theme/           # Color.kt ("Muted Wine" palette), Theme.kt (fixed dark scheme), Type.kt
│       │           ├── LinxTopBar.kt    # top bar with the drop icon (all screens); colour passed in, status-bar icon contrast
│       │           ├── MeasurementStyle.kt # current reading → range colour / stale grey, shared by value card + top bar
│       │           ├── MainScreen.kt    # shell: bottom navigation Glucose (default) · Stats · Settings (3 tabs since 2026-12-06: AGP/Variability/GMI as Stats sub-tabs, Sensor merged into Settings; tab state declared before the overlays so it survives them), picker + event-log overlays, Back → Glucose
│       │           ├── ScreenState.kt   # one immutable state per tab (item 17): GlucoseUiState, StatsUiState, SettingsUiState — built in MainViewModel (`glucoseUi`/`statsUi`/`settingsUi`, `combine` + `WhileSubscribed`)
│       │           ├── Previews.kt      # Android Studio @Previews with synthetic data (never real readings/MAC): glucose card, averages + TIR, Glucose tab, Stats › TIR, Settings, explanation card; large-font (1.5×) variants
│       │           ├── VariabilityScreen.kt # Stats sub-page (2026-12-06, from the Grafana-style sketch): period 7/14/30/90 d, big CV + traffic-light strip, SD, mean + GMI (≥ 14 d), this vs previous 7 days, CV trend 30/60/90 d (daily dots + rolling 7-day line), explanation
│       │           ├── GmiScreen.kt     # Stats sub-page (2026-12-06, from the GMI dashboard sketch): period 14/30/90 d, big GMI + mmol/mol + traffic-light strip (< 7 / 7–8 / > 8 %), disclaimer, data sufficiency ring (covered days of 90), GMI per period, 90-day average trend (daily dots + 14-day line, GMI 7/8 % lines), monthly GMI bars (12 months, ≥ 14 covered days, running month faded), GMI → mmol/mol table
│       │           ├── AgpScreen.kt     # Stats sub-page (2026-12-06, from the AGP dashboard sketch): period 14/30/90 d, summary (covered days, average, GMI, CV), AGP chart (median, 25–75 / 5–95 % bands, 0–22 mmol/L, 3.0/3.9/10.0 lines, night 23–06 + meal zones 7–9/12–14/18–20), five consensus TIR bands donut + table with goals, note
│       │           ├── TirScreen.kt     # Stats sub-page TIR (M15 item 16, 2026-12-06): period 7/14/30/90 d (calendar days incl. today), big % in range + coverage / collecting text, stacked bar, five consensus bands with time/day + goals (`goal` shared with AGP), per-day stacked bars (% in range on top for ≤ 14 d, today and days < 70 % faded, baseline), note
│       │           ├── StatsScreen.kt   # Stats tab (layout A, 2026-12-06): TabRow AGP · TIR · Variability · GMI (AGP first, default page) + HorizontalPager (swipe); page kept in MainScreen, title bar shows the page name
│       │           ├── ExplainCard.kt   # foldable explanation at the bottom of each Stats page (item 10): headline always shown, details behind "What does this mean?" (GMI disclaimer with ⚠)
│       │           ├── StatsCommon.kt   # shared stats helpers (item 17): tirColor, goal, cvColor, gmiColor, collectingText, TrafficStrip, one()/mmolText()
│       │           ├── SegmentedChoice.kt # small segmented buttons (chart range, periods)
│       │           ├── TimeInRangeCard.kt # 24 h time in range: vertical 92 dp bar, 4 bands (low/mid/mid-high/high), ranges left, % right aligned to the segments, bracket = 3.9–10.0 (2026-12-06)
│       │           ├── AveragesCard.kt  # 24 h + overnight (03–07) averages on a 3–10 scale (numbered 3 … 10 with notches since item 11), typical range shaded (layout D, 2026-12-05)
│       │           ├── GlucoseScreen.kt # tab 1, one scrolling page (plan C, 2026-12-06): glucose card, connection hint, **readings card right under the value** (range buttons + list toggle + chart/list in one card; heading only in list mode since the 7 d / 14 d buttons, 2026-12-06), averages, time in range; chart fixed 170 dp ⇄ short list (last 60 readings, non-lazy) + "Show all" → full lazy list screen (Back returns), server line at the end
│       │           ├── GlucoseCard.kt   # current-value card (value, arrow, age, warnings, 15-min change, time left) — split from GlucoseScreen (item 17)
│       │           ├── ReadingsList.kt  # short list (last 60) + full lazy list with "N min missing" gap rows — split from GlucoseScreen (item 17)
│       │           ├── ChangeIndicator.kt # 15-min change on the glucose card (plan B4, 2026-12-06): signed number in the card's text colour + "mmol/L", small vertical colour bar (+3.0 top … −2.0 bottom, clamped) on a transparent background, white pointer on the LEFT of the bar; colours `Change*`
│       │           ├── TrendArrow.kt    # trend arrow drawn as a vector (→ ↗ ↑ ⇈ …), next to the value on the glucose card
│       │           ├── ChartViewport.kt # pure: visible window (live = ends now), presets 2/8/24 h/7 d/14 d (`presetLabel`), pinch/drag transform clamped to 1 h – 14 d inside the last 14 days, tick step (… 3 h, 6 h up to 3 days, then whole days), `isMultiDay`
│       │           ├── GlucoseChart.kt  # Canvas line chart, viewport from ChartViewport (range buttons + pinch/drag/double-tap; vertical drags left to the page scroll), line coloured by range, target band 3.9–10.0, breaks at gaps; `older` = 14 days of stored readings (`SensorController.chartHistory`, all sensors, refreshed every 10 min while on screen) before the session's last 24 h; > 1 day: thinner line, averaged per 2/5 min (`ChartMath.downsample`, gap limit widened by 2 buckets), day labels (weekday ≤ 8 days, else date) mid-day; y range over max(24 h, window); **day tags** (≤ 1 day, 2026-12-07, sketch B): "‹ MM.dd EEE" at the plot's left edge (date only when a midnight is in view, hidden if it would run into the first midnight tag), dashed mauve line + "MM.dd EEE ›" at each local midnight (`ChartMath.midnights`, DST-safe; tag dropped near the right edge; verified on the phone 2026-12-07)
│       │           ├── ChartMath.kt     # pure: y range (≥ 3–12), y ticks, gap segments, range runs (split at boundaries), local-hour time ticks + midnights (DST-safe), downsample per bucket (gaps kept)
│       │           ├── GlucoseRange.kt  # pure: 6 bands for the measurement colour (on the displayed value)
│       │           ├── SensorScreen.kt  # SensorSection (top of Settings: status card with traffic-light dot CvGood/CvBorderline/CvHigh — Ready / on the way / stopped, sensor day, Connect/Disconnect, Event log row "Last reading HH:mm") + EventLogScreen (full screen, back arrow / BackHandler, "Refresh now" in the top bar while Ready, measurement colour)
│       │           ├── EventLogScreen.kt # full-screen event log (back arrow, measurement colour, "Refresh now") — split from SensorScreen (item 17)
│       │           ├── SettingsScreen.kt # last tab (option B, 2026-12-06): sensor section (slot) + menu Alarms · Server upload · Background running · Pause without sensor (M17) · Storage, each its own tappable card (one-line summaries, problems in red) → `SettingsSubPage` (full screen, back arrow + BackHandler, measurement colour; page state `settingsPage` in MainScreen) with AlarmCard / UploadCard / PowerCard / StorageCard; version
│       │           ├── SettingsSummary.kt # pure: menu summaries (alarms "Urgent low < 3.0 · High > 13.0" / "All off", storage "3 745 readings")
│       │           ├── AlarmCard.kt     # alarm switches, threshold/snooze steppers, test, sound settings, permission warnings
│       │           ├── DevicePicker.kt  # sensor picker screen (full-screen overlay)
│       │           └── PowerCard.kt     # rememberPowerStatus() + background-running card (red badge on Settings tab when not OK)
│       └── test/java/com/example/linxlogger/
│           ├── CgmParserTest.kt       # parser + trend tests with real captured bytes
│           ├── DeviceSelectionTest.kt # auto-selection rules
│           ├── IdlePolicyTest.kt  # M17 pause threshold, states that never pause, resume with a new / still-running sensor
│           ├── ReliabilityTest.kt     # backoff + loss classification
│           ├── CgmConnectionTest.kt   # M14/T4 with fakes: join-only (no client while the link is down, join 2 s after link-up, other devices ignored), setup → Ready, backfill/resume offsets, only RACP written (never 0x2AAC), record clock, empty/busy retries, F003 tick gap, CRC drop, link loss, 133, stale callbacks, session end/stopped, Bluetooth off/on, user disconnect
│           ├── RacpTest.kt / GattOpQueueTest.kt # RACP encoding; op queue order, skip, wait, clear
│           ├── SettingsSummaryTest.kt # Settings menu summaries
│           ├── ChartMathTest.kt       # chart axes, gaps, range runs, DST ticks, midnights (DST days), downsampling
│           ├── ChartViewportTest.kt   # presets + labels, live zoom, clamping to 1 h – 14 d, pan, focus zoom, tick steps
│           ├── GlucoseRangeTest.kt    # range boundaries on the displayed value
│           ├── NotificationContentTest.kt # notification text
│           ├── PowerAdviceTest.kt     # vendor detection + battery steps
│           ├── PersistenceTest.kt     # backfill offsets + entity mapping
│           ├── RetentionTest.kt       # 90-day boundary, weighting, severe exclusion, sensor label
│           ├── AveragesTest.kt        # averages, coverage, severe exclusion, night window incl. DST
│           ├── SensorTimeLeftTest.kt # wording per range, urgency, ended, unknown end
│           ├── GlucoseDeltaTest.kt # change bands + float noise, displayed-value difference, 13–17 min window, severe, signed text
│           ├── DailyTirTest.kt        # band counts on the displayed value, per-day bars + totals + coverage, severe excluded, aggregate TIR counts merge (unknown stays unknown)
│           ├── AgpTest.kt             # percentiles, consensus bands, local slots, flat/spread profiles, severe + thin slots, period window
│           ├── VariabilityTest.kt     # moments/merge, CV + GMI traffic lights on the displayed value, period coverage + GMI, week comparison, daily/rolling trend + 14-day mean, monthly GMI, DST day, retention Σ²
│           ├── AlarmEvaluatorTest.kt  # alarm thresholds, in-a-row rule, hysteresis, snooze/re-alert, stale/severe, backfill, signal loss, texts
│           └── UploadTest.kt          # URL/secret/name rules, Nightscout mapping, HTTP results, batches + trend, status text, upload guard
│       └── androidTest/…/             # on device: ReadingDaoTest, MigrationTest (v1→…→v5), RetentionJobTest (100 days synthetic → 90 d raw + 240 hourly with TIR counts), UploadSyncTest (fake server)
```

## Server Project (InfluxDB + Grafana; Nightscout optional)
(Merged 2026-12-05 from the user's server plan; **revised 2026-12-05: option A** — the app writes **directly to InfluxDB**, Nightscout stays as an optional upload target. App milestones stay below.)

### Goal
Glucose data in the user's **existing InfluxDB 2.8 + Grafana 10.0.3** on the Synology NAS, reusing that stack as much as possible — **no new containers on the NAS**. **Fully reproducible:** one `setup.sh` restores the whole server configuration from scratch after a disaster.

### Decision (2026-12-05)
- **Option A chosen:** InfluxDB is the main upload target; the finished Nightscout uploader (M10b) stays as an option — Settings → "Server type: InfluxDB / Nightscout" (one active target at a time; `uploadedAt` stays a single column).
- **Why not Nightscout + MongoDB as the main path:** Nightscout can only store in MongoDB (mandatory), and there is no standard way to get its data into InfluxDB — it needed a copy job (Telegraf or a Flux task) and 2 new images (MongoDB + one Nightscout per user). Grafana reading Nightscout directly (Infinity plugin) can't aggregate (90-day TIR = ~130 k readings per refresh) and wouldn't use InfluxDB. The user only needs Grafana; Nightscout's site and follower apps are not needed now.
- **Given up (unless the Nightscout target is chosen):** Nightscout website/reports, follower apps (xDrip+, Nightguard, GlucoDataHandler), Nightscout treatments.
- The M10a Nightscout Docker setup stays in the repo as an optional/test server.

### Infrastructure
- **Existing on the NAS:** InfluxDB 2.8, Grafana 10.0.3 with a provisioning folder structure, all in Docker. **Nothing new to run** — only a bucket, tokens, a datasource and a dashboard.
- **Networking:** Tailscale for remote access — the phone is behind double NAT (mobile network / CGNAT), so no port forwarding is possible; Tailscale's NAT traversal (relay as fallback) handles it.
- **Data flow:** LinxLogger app → `POST /api/v2/write` (line protocol) → InfluxDB bucket → Grafana (Flux datasource).
- **InfluxDB is the source of truth** ⇒ it needs a real backup (see Disaster recovery).
- **Local testing:** `server/influx/docker-compose.local.yml` runs `influxdb:2.8` + `grafana/grafana:10.0.3` on the notebook (the user's exact versions) with the **same provisioning folder layout** as the NAS, so `setup.sh` and the dashboard are tested against identical software.

### Server milestones (user's MS1–MS5 → roadmap IDs)
| User's plan | Roadmap | Status |
|---|---|---|
| MS1 — docker-compose with env-file config | **M10a** (Nightscout, now optional) ✅ + **M12a** local InfluxDB/Grafana compose | Nightscout part done |
| MS2 — `setup.sh`: Grafana datasource yaml, InfluxDB bucket (+ tokens, dashboard) | **M12a** | planned |
| MS3 — Local test: POST to the server, data in InfluxDB + Grafana | **M12a** | planned |
| MS4 — Deploy to Synology, same `setup.sh` with Synology paths | **M12b** | planned |
| MS5 — Tailscale access verified from the Android phone | **M13** | planned |

### File structure
```
server/
├── influx/                          # M12a — main server (InfluxDB + Grafana)
│   ├── docker-compose.local.yml     # local test only: influxdb:2.8 + grafana:10.0.3 (the NAS uses its existing ones)
│   ├── .env.example                 # committed template (URLs, org, admin token, paths, user names)
│   ├── .env                         # git-ignored: admin token, created tokens, paths
│   ├── grafana/
│   │   ├── provisioning/datasources/linxlogger-influxdb.yaml   # Flux datasource, read token via env
│   │   ├── provisioning/dashboards/linxlogger.yaml             # dashboard provider
│   │   └── dashboards/linxlogger.json                          # current value, 24 h, TIR/TAR/TBR, GMI, per user
│   ├── setup.sh                     # idempotent: checks, bucket, tokens, provisioning copy, Grafana restart, test write
│   ├── backup.sh                    # influx backup → archive (+ restore notes)
│   └── smoke-test.sh                # write test point → read it back → delete; wrong token → 401
├── docker-compose.yml, .env(.example), smoke-test.sh, seed.sh   # M10a Nightscout — optional target
└── README.md
```
(Final names may still change during M12a; the user's plan called the folder `nightscout/` and the env file `nightscout.env`.)

### Disaster recovery
`git clone` + fill `server/influx/.env` + `./setup.sh` = **full restore of the configuration** (bucket, tokens, datasource, dashboard), no manual steps. **Data:**
- **InfluxDB** is the original: regular `influx backup` (operator token, via `backup.sh` / scheduled) and Hyper Backup of InfluxDB's data folder; restore with `influx restore`.
- Without a backup, the phones re-send what they still hold (90 days raw, up to 180 days if not yet uploaded — "Re-sync all").
- New tokens after a restore ⇒ the phones need the new write token (Settings).

## Milestones
## Milestones

### ✅ M1 — Raw BLE Reader
Connect with hardcoded MAC, subscribe, show raw bytes while the Linx app stays connected.

### ✅ M2 — Protocol Research & Decoding
Done 2026-12-03. See **Protocol Reference** above. Key outcome: no live `2AA7` push; data is pulled via RACP. No session-start handshake needed.

### ✅ M3 — Data Parsing & Display
Done 2026-12-03, verified on device. Parser (glucose, time offset, status annunciation, CRC), session start → wall-clock time, session run time → "Sensor day X of 15 · ends …", adaptive RACP polling (~5 s after each record), mmol/L glucose card with computed trend arrow and sensor warnings (severe ⇒ value greyed), history newest-first with "N min missing" gap rows and ⚠ on flagged records, permission-denied error, unit tests.

### M4 — BLE Scanner + Device Persistence (implemented, reconnect untested on device)
**Finding:** the sensor **does not advertise while the Linx app is connected** — a 10 s scan finds nothing. The sensor shows up as a bonded LE device named `LinX-<serial>` (e.g. `LinX-XXXXXXXXXX`); Android has no cached service UUIDs for it. So **bonded devices are the primary source**, the scan is secondary (finds unpaired / advertising sensors, shown greyed out — we never bond ourselves).

Implemented (`device/` package):
- `DeviceScanner` — bonded LE/DUAL devices + `getConnectedDevices(GATT)` (= "Linx app is connected to it") + 10 s unfiltered scan matched on CGM service `0x181F` or a `LinX…` name.
- `DeviceSelection.choose()` (pure, unit-tested) — auto-picks without asking: (1) a bonded LinX device connected to the Linx app that differs from the saved one ⇒ **sensor changed, switch**; (2) saved device; (3) the only connected LinX; (4) the only bonded LinX; (5) `BuildConfig.LINX_DEVICE_MAC` if not the placeholder; else open the picker.
- `DeviceStore` — DataStore (`device` prefs: `mac`, `name`).
- Auto-connect on launch when permissions are already granted (`MainActivity` → `autoStartOnce()`).
- Picker screen (`ui/DevicePicker.kt`) via "Change" in the status card; CGM-like devices first, other paired devices behind a toggle. Re-picking the active sensor does not reconnect.
- Auto-reconnect: on unexpected link loss state → `WaitingForSensor`, our GATT client is closed and we wait for the Linx app to re-make the link, then join it (ACL broadcast); history kept, first poll after rejoining backfills the gap. Fallback checks with backoff — see M5.

Remaining: verify auto-reconnect on device (walk out of range), verify sensor-change auto-switch at the next sensor change (current sensor ends 2026-12-10 18:07).

### M5 — Reliability & Reconnection (implemented, not yet verified on device)
Pure logic in `ble/Reliability.kt` (unit-tested in `ReliabilityTest.kt`); wiring in `BleManager` + `MainViewModel`.

**Connection states** (`BleState`): `Connecting → DiscoveringServices → Connected → Ready`; on trouble `WaitingForSensor(attempt, nextRetryAt)`, `BluetoothOff`, `SessionEnded(stoppedEarly, endedAt)`, `Error` (permanent only, e.g. CGM service missing — never auto-retried), `Disconnected` (user).

- **Exponential backoff** (`ReconnectBackoff`): every `joinOrWait` arms a fallback check; if not `Ready` by then ⇒ close and, **only if the sensor link is up**, a fresh direct `connectGatt(autoConnect=false)`; otherwise keep waiting. Delays 15 s, 30 s, 1 min, 2 min, 4 min, then 5 min cap, ±20 % jitter. Reset on `Ready`. The primary trigger is `ACTION_ACL_CONNECTED` (the Linx app reconnected), independent of the backoff. (Until 2026-12-04 this used a pending `autoConnect=true`, which locked the Linx app out — never go back to that.)
- **GATT error 133** on disconnect ⇒ close and re-check after 1 s (join if the link is up, else wait).
- **Service discovery failure** ⇒ treated as transient (watchdog retries), not `Error`.
- **Bluetooth adapter off/on** (`ACTION_STATE_CHANGED` receiver, `RECEIVER_NOT_EXPORTED`): off ⇒ close GATT, state `BluetoothOff`; on ⇒ reset backoff, reopen after 1.5 s. `connect()` while BT is off ⇒ `BluetoothOff` (connects when it comes on).
- **Temporary loss vs session over** (`LinkDiagnosis.classify`): on link loss, if status octet bit 0 "session stopped" ⇒ `SESSION_STOPPED`; else if now ≥ session start + run time ⇒ `SESSION_EXPIRED`; else `TEMPORARY`. Session over ⇒ `SessionEnded`: stop polling, close GATT, no reconnects. Also checked on every CGM Status read while connected, and by a timer at session end + 90 s.
- **Session end persisted** in DataStore (`DeviceStore.sessionEnd`, cleared when a different sensor is saved). On app start a saved sensor whose end has passed is shown as `SessionEnded` without connecting.
- **Sensor change while running**: every 30 s while `SessionEnded` or `WaitingForSensor`, `MainViewModel` re-runs `DeviceSelection.choose()`; `SENSOR_CHANGED` (Linx app connected a different bonded LinX) ⇒ save + connect the new sensor.
- **Gaps:** after reconnect the first RACP round backfills `≥ lastOffset + 1`; logged as "Back online after N min — M reading(s) backfilled". CGM-side gaps (sensor itself missing minutes) show as "N min missing" rows (M3).

Remaining (needs the phone): link loss by distance (≥15 m for a few minutes), Bluetooth off/on (briefly disconnects the Linx app too — only with the user's OK), app restart after session end, sensor change (current sensor ends 2026-12-10 18:07).

### M6 — Background Foreground Service (implemented, verified on device)
**Architecture:** `LinxApp` (Application) holds a process-wide `SensorController`, which owns `BleManager`, `DeviceStore`, `DeviceScanner`, sensor selection and the sensor-change watcher (moved out of the ViewModel). `MainViewModel` is a thin UI layer (only picker visibility). `GlucoseService` keeps the process alive.
- `GlucoseService` — foreground service, type `connectedDevice` (needs `FOREGROUND_SERVICE_CONNECTED_DEVICE` + granted `BLUETOOTH_CONNECT`, otherwise it stops itself). `START_STICKY`. Ongoing, silent notification on channel `glucose` (IMPORTANCE_LOW), **visible on the lock screen** (`VISIBILITY_PUBLIC`); tap opens the app.
- **Look:** custom `RemoteViews` layout (`res/layout/notification_glucose.xml`) in `DecoratedCustomViewStyle`: value + arrow 34 sp bold, "mmol/L" + status beside it (collapsed custom views are ~48 dp tall on Android 12+ ⇒ one row). **Colour = the measurement card's** (range colour, grey when stale/faulty, dark text `#1E1A1C` on the pastel range colours, white on the alarming red; burgundy `#800020` + white only without a reading) via `setColorized(true)` (allowed for foreground-service notifications — Samsung honours it, whole card coloured) plus the same colour as layout background (`R.id.root`) as fallback. Verified 2026-12-05: in range ⇒ `color=0xff669664`. No filler text when all is well. **15-min change (version B, 2026-12-06):** `delta_group` at the right end of the row = signed number (20 sp, text colour) + `ChangeBarBitmap` (16 × 36 dp bitmap, same look as `ChangeIndicator`, RemoteViews can't draw shapes); `NotificationContent.delta` only with a current, non-grey reading and empty status text. **Expanded view** (`notification_glucose_big.xml`, same row ids + a full-width chart, no side padding; no buttons and no 24 h panel — both removed by the user 2026-12-06): `NotificationContent.chart` (last 3 h, severe left out, end = now rounded down to the minute so it re-posts at most once a minute). Plain title/text are still set (accessibility, Wear OS).
- Notification text is built by the pure `NotificationContentBuilder` (unit-tested): title `5.6 mmol/L →`, `bigValue` `5.6 →`; when the reading is > 5 min old the arrow is dropped and the text says "last reading N min ago"; otherwise status text ("Sensor out of reach — reconnecting", "Bluetooth is off", "Sensor session ended — insert a new sensor"). A 30 s ticker refreshes the age.
- **Android drops notification updates above ~5/s per app** — a backfill produced ~18/s and the final state was lost (notification stuck on a 101-min-old value). Updates are now conflated and posted at most once per second.
- Only mark a notification as shown after a successful `notify()` (otherwise content computed while notifications were blocked is never posted).
- **Monitoring flag** (`DeviceStore.monitoringEnabled`, tri-state): null = first run, true = Connect, false = user pressed Disconnect. Launch auto-connects unless false. Disconnect stops the service. Opening the app while the service runs only attaches (no reconnect).
- `BootReceiver` (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, non-exported) starts the service only if monitoring is true. Verified: service restarts by itself after `installDebug`.
- Permissions requested on launch: Bluetooth (required) + `POST_NOTIFICATIONS` (Android 13+, optional — the service runs without it, just no visible notification).
- **Screen-off polling (M7 groundwork):** `Handler` timers freeze in deep sleep. (1) We register locally (no CCCD write) for the Linx app's proprietary **`F003`** notification, which the sensor sends every minute right after storing a record — its arrival wakes the CPU and triggers our RACP poll (skipped if polled < 20 s ago). (2) A partial wake lock (`LinxLogger:poll`, ≤ 15 s, acquired already on the binder thread) covers each poll round. The timer stays as fallback.

### ✅ M7 — Power Optimization
Done 2026-12-04, verified on device (Samsung, One UI 7, Android 15).
**Finding:** the Linx app (`com.microtech.aidexx.mgdl`) is on the battery-optimisation allowlist (standby bucket 5 = EXEMPT). Ours wasn't until the user allowed it.
- **Battery status card** (`ui/PowerCard.kt`): red "Readings may stop when the screen is off" while not allowlisted or background-restricted, with buttons; collapses to "Background running: allowed ✓" + optional "Phone tips". Re-checked on every resume.
- `power/PowerAdvice.kt` (pure, unit-tested): vendor detection (`Build.MANUFACTURER`) + steps. Samsung: App info › Battery › **Unrestricted** (also keeps it off "Sleeping apps"); Xiaomi: Autostart + Battery saver "No restrictions"; Huawei: App launch › manage manually.
- `power/PowerSettings.kt`: `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (permission `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`; fallback: allowlist screen), App info, vendor autostart activities with fallback to App info.
- **Wake lock strategy:** no long-held locks. `LinxLogger:poll` (≤ 15 s) per RACP round, acquired already on the binder thread when the F003 tick arrives; `LinxLogger:connect` (≤ 20 s) from link-up to Ready.
- **Doze-safe watchdog** (`service/WatchdogAlarm.kt`): `setAndAllowWhileIdle` ~every 5 min (no exact-alarm permission). If Ready but no poll for 2.5 min ⇒ poll (also resets a stuck RACP round); if not connected ⇒ fresh connect attempt. Armed by `GlucoseService`, cancelled on Disconnect. **Cold start:** if the alarm fires into a fresh process (app killed, service not restarted), the receiver checks the persisted monitoring flag and restarts `GlucoseService` + re-arms — verified: after repeated kills Android delayed its own sticky restart to 16 s, the watchdog restarted monitoring in 0.3 s. Also survived a **force-stop** on the Samsung (alarm not cancelled): app back after 7½ min, 8 missed readings backfilled — don't rely on that on other vendors.
- **Doze test** (forced deep idle, simulated unplug, 6 min): 6/6 readings, each ~1 s after the F003 tick; watchdog alarm delivered in Doze. Commands: `adb shell dumpsys battery unplug; adb shell dumpsys deviceidle force-idle` … `adb shell dumpsys deviceidle unforce; adb shell dumpsys battery reset`. Forcing Doze also affects the Linx app — ask the user first.
- Not verified: real overnight Doze (unplugged, stationary), and behaviour if the Linx app is force-stopped (no F003 ticks ⇒ the Handler timer and the 5-min watchdog are the only drivers).

### M8 — Local Database (Room) (implemented, verified on device)
- **Room** (`data/`): `AppDatabase` v1 (`linxlogger.db`), table `readings`, **composite PK (sessionStartMillis, timeOffsetMin)**, index on `epochMillis`. Columns: raw `mgdl`, status/calTemp/warning octets, `epochMillis`, `sensorMac`, `receivedAtMillis`. Insert = `OnConflictStrategy.IGNORE` (records are immutable; backfill overlap is a no-op). KSP `2.0.21-1.0.28`, Room 2.6.1.
- **Schemas exported** to `app/schemas/` (committed). M9 adds a table ⇒ bump version + write a `Migration`. **Never `fallbackToDestructiveMigration`** — it would wipe the glucose history.
- **Data flow:** `BleManager` keeps no history any more. It passes CRC-valid records to `recordSink` → `SensorController` inserts them. The UI and the notification read `SensorController.readings` back from Room (last 24 h of the displayed session, window slides every 10 min). History is visible before the sensor reconnects (the newest stored session is shown at once).
- **Resume instead of re-download:** when the session start is known (and nothing is in memory), `BleManager` asks `storedOffsetLookup` (→ `ReadingDao.maxOffset`) and **defers polling until it answers** (timeout 10 s) — otherwise the first poll could fetch only 3 h and leave an older gap unfilled for good; `Backfill.from()` (pure, tested) requests `≥ lastKnown + 1`, capped at 24 h (`MAX_MIN = 1440`); with no history `≥ current − 179`.
- New session ⇒ no clearing; old readings stay in the DB under their own session key.
- Verified: force-stop + restart ⇒ "Resuming after stored offset 12556", RACP `≥ 12557`, no re-download; DAO tests pass on device (`ReadingDaoTest`, in-memory DB: `am instrument -w -e class com.example.linxlogger.ReadingDaoTest com.example.linxlogger.test/androidx.test.runner.AndroidJUnitRunner` after installing the androidTest APK). **Running instrumented tests force-stops the app** ("finished inst") — reopen it afterwards (or the watchdog brings it back within ~5–9 min).
- Phone reboot verified 2026-12-05: the service started by itself after boot. No retention/pruning yet (~1 440 rows/day ≈ 0.2 MB/day — negligible).

### Roadmap (restructured 2026-12-04; M12a/M12b/M13 moved after M15 on 2026-12-05)
Order and dependencies — **the table is in execution order: M11 → M14 → M15 → M12a → M12b → M13 → M16** (IDs kept). **Start a milestone only when the user explicitly asks for it.** The test track **T** is independent and runs alongside any milestone.

| # | Milestone | Depends on | Why this order |
|---|---|---|---|
| M9 | Data retention & downsampling | M8 | Keeps the DB small; the 90-day raw window (14 days until 2026-12-06) is the buffer for infrequent uploads (M10b) |
| M10a | Server: Nightscout in Docker on the dev notebook, one instance per user | — | Server built and tested on its own (scripts, browser) before any app code |
| M10b | App → server upload: multi-user, incremental | M8, M9, M10a | First server integration in the app; upload happens when phone and notebook are home |
| M11 | Low / high glucose alarms (implemented 2026-12-05) | M8 | Independent of the server. Uses the existing Settings tab; prioritised before the server moves (user, 2026-12-04) |
| M14 | Code refactor | M10b, M11 | Refactor once the upload and alarm code exist, so they are covered too (the InfluxDB uploader, M12a, is built on the refactored code); makes T4 possible |
| M15 | ✅ UI review & refactor (done 2026-12-07) | M9, M14 | Long-range history needs M9 aggregates; built on the cleaned-up state APIs |
| M12a | App → InfluxDB upload + local InfluxDB/Grafana test stack + reproducible `setup.sh` | M10b, M15 | Moved after M15 (user, 2026-12-05); reuses the user's existing NAS stack; everything verified on the notebook first with the same versions (MS1–MS3) |
| M12b | Deploy to the Synology NAS (existing InfluxDB/Grafana, no new containers) | M12a | Always-on server instead of the notebook, same `setup.sh` (MS4) |
| M13 | Remote server access via Tailscale | M12b | Same upload, reachable from anywhere, phone behind double NAT (MS5) |
| M16 | Extras: CSV export, mg/dL toggle | M15 | Lowest priority |
| M17 | Long pause / stopped using the sensor (added 2026-12-07; implemented 2026-12-07) | M5, M6, M11 | Independent of the server; started before M12a (user, 2026-12-07) so the sensor end on 10 Dec can test it |
| M18 | Daily export InfluxDB → Google Sheets (added 2026-12-07, user's spec) | M12a (M12b for the NAS) | Needs readings in InfluxDB first. Order not decided yet |
| T | Testing track (independent) | — | Run any time; items unlock as milestones land |

### M9 — Data Retention & Downsampling (implemented 2026-12-04, **revised 2026-12-06**, verified with on-device tests)
Keep the database bounded while keeping full detail where it matters.

**Revised 2026-12-06 (M15 item 16, user decision after a size estimate):** raw readings are kept **90 days** (AGP and TIR need every reading; 90 d is their longest period), then **hourly aggregates forever** with the five TIR band counts — **no daily level** any more. Estimated ~18 MB raw (constant) + ~0.9 MB/year hourly ⇒ ~27 MB after 10 years. Alternatives considered: 180 days raw (~44 MB after 10 y — rejected, nothing in the app uses 91–180 d in detail), everything raw forever (~75 MB/year — rejected), the old 14 d / 60 d hourly / daily (~3 MB, but TIR/AGP limited to 14 days). The retention period is one constant (`Retention.RAW_KEEP_DAYS`).

| Age of reading | Stored as | Rows (approx.) |
|---|---|---|
| 0 – 90 days | **raw, 1 per minute** (`readings`) | ≤ 129 600 |
| > 90 days | **hourly** aggregate (`readings_hourly`), kept forever | 8 760 / year |

**Implementation:** pure rules in `data/Retention.kt` (`rawBoundary`, `canRollUpHour`, `aggregate` excluding severe, weighted `Aggregate.merge`, `TirCounts` = readings per `TirBand` on the displayed value); table `HourlyEntity` (PK `hourStartMillis`; `avgMgdl`, `minMgdl`, `maxMgdl`, `count` (60 = full hour), `sensorMac`, `sumSqMgdl` (v4), `veryLowCount`/`lowCount`/`inRangeCount`/`highCount`/`veryHighCount` (v5; NULL = unknown, `tir` null unless all five are set)); `RetentionDao.rollUpHour` = one `@Transaction` per hour (aggregate → merge into an existing row → upsert → delete raw); `RetentionJob` walks the data hour by hour (gaps skipped); `RetentionWorker` (WorkManager 2.10) daily + once per process start. `AppDatabase` is a process singleton. Raw boundary = whole UTC hour ≥ 90 days ago. Settings › Storage shows readings + hourly summaries.
- **Buckets:** UTC epoch hours (DST-proof). Local days, weeks and months are summed from hours in the stats code.
- **Excluded from aggregates:** CRC failures (never stored) and readings flagged **severe** (`SensorStatus.isSevere`).
- **Upload guard (M10b, ✅):** while upload is configured, an hour holding readings **not yet uploaded** stays raw until they are uploaded, hard cap **180 days** (was 60). Decided 2026-12-04: keep raw until uploaded.
- **DB v5 migration (2026-12-06):** adds the five count columns to `readings_hourly` (existing rows NULL) and **drops `readings_daily`** — safe because no daily row existed anywhere (the first roll-up would have been 18 Dec). Real DB migrated on the phone 2026-12-06 (history intact, polling resumed). Never destructive otherwise; never `fallbackToDestructiveMigration`.
- **Verified:** unit tests (`RetentionTest`, `DailyTirTest`, `UploadGuardTest`); on the device `MigrationTest` (7 tests incl. v4→v5 and v1→v5), `RetentionJobTest` (100 days synthetic: 90 d raw, 240 hourly rows, each with TIR counts summing to its count, severe excluded, second run no-op), `UploadSyncTest` (guard at 100 days). Not yet observed: the first real roll-up (data from 4 Dec 2026 ⇒ early March 2027).

### M10a — Server: Nightscout in Docker on the Dev Notebook (testable on its own) — ✅ done 2026-12-04
**Result:** `server/` = `docker-compose.yml` (Mongo 4.4 + `nightscout/cgm-remote-monitor:15.0.9` per user, both native arm64; Mongo port not published), `.env.example` (committed) / `.env` (git-ignored, random secrets generated locally, values with spaces quoted — the scripts source it), `smoke-test.sh`, `seed.sh`, `README.md`. Settings: `AUTH_DEFAULT_ROLES=denied` (nothing readable without the secret; the browser needs ☰ → Authenticate once), `DISPLAY_UNITS=mmol`, `INSECURE_USE_HTTP=true`, minimal plugins. **No sound (user request 2026-12-04):** `ALARM_URGENT_HIGH/HIGH/LOW/URGENT_LOW/TIMEAGO_WARN/TIMEAGO_URGENT=off`, `ERRORCODES_*=off`, `ALARM_TYPES=simple`, `DISABLE: ar2 simplealarms treatmentnotify errorcodes` — `status.json` shows all `alarm*` false and none of those plugins enabled. Note: `ALARM_TYPES=simple` auto-enables `simplealarms`, hence it's in `DISABLE` too. **Range (2026-12-04):** `BG_TARGET_BOTTOM=70`, `BG_TARGET_TOP=180`, `BG_LOW=54`, `BG_HIGH=250` (mg/dL = 3.9 / 10.0 / 3.0 / 13.9 mmol/L, international consensus, same bands as the app) — Nightscout's defaults were 80/180/55/260. Used by Reports → Distribution (TIR/TAR/TBR) and the chart lines.
**Verified:** smoke test ALL PASSED for 2 users on `localhost` and via the LAN IP; it reports FAILED when a site is down. The phone reaches both ports over Wi-Fi (raw HTTP via `adb shell nc` — keep stdin open with `(printf …; sleep 3) | nc`, otherwise the reply is lost). 2 880 seeded readings survive `docker compose down && up -d`. `mongodump` → `mongorestore` into a throw-away container restores everything (the M12b migration path). Docker Desktop's listener passed the macOS firewall without a prompt.
**API findings (for M10b):** with `denied`, even `status.json` needs the `API-SECRET` header (401 otherwise) — fine for "Test connection". POST returns the stored entries (200); a repeated POST of the same `date`+`type` does not duplicate. The `·` in `device` round-trips. `DELETE /api/v1/entries?find[device]=…` (authenticated) works.
**Still to do by the user:** open `http://<notebook IP>:1337` in the phone's browser, authenticate, look at the seeded chart in mmol/L.

A working, tested server **before any app code** — verified with scripts and a browser, no phone app needed. (Split from M10 on 2026-12-04 so the server can be tested separately.)

#### Setup
- **`server/docker-compose.yml`** (committed): one `mongo` + one `nightscout/cgm-remote-monitor` per user (ports 1337, 1338, …), each user its own Mongo database. Secrets in `server/.env` (**git-ignored**; commit `server/.env.example`).
- Nightscout env: `API_SECRET` (≥ 12 chars), `INSECURE_USE_HTTP=true` (plain HTTP on the LAN), `DISPLAY_UNITS=mmol`, `CUSTOM_TITLE=<user name>`, `ENABLE=careportal iob cob`… (minimal). Check the images run on Apple Silicon (arm64).
- Phone reaches it at `http://<notebook LAN IP>:1337` (Docker Desktop publishes ports on all interfaces; allow the macOS firewall prompt). The IP can change ⇒ DHCP reservation in the router, or update the URL in Settings.
- **The notebook is often asleep or away** ⇒ the server is unreachable much of the time. That's the normal "waiting" case of the incremental upload — a good real-world test of it.
- Data in a named Docker volume; moved to the NAS in M12b.
- **One Nightscout per user** (decided 2026-12-04): own container, port/URL, API secret, site title = user name, own Mongo database. Adding a user = one more service block + `.env` entries.
- **`server/README.md`**: start/stop (`docker compose up -d` / `down`), add a user, logs, where the data lives, how to find the notebook's LAN IP.

#### Separate test (`server/smoke-test.sh`, no app involved)
Uses `curl` with the same requests the app will send (M10b), per user (URL + secret from `.env`):
1. `GET /api/v1/status.json` → 200, Nightscout version, units mmol.
2. `POST /api/v1/entries` with `API-SECRET: <sha1>` and 3 synthetic `sgv` entries (`"device": "LinxLogger · smoke-test"`) → 2xx.
3. `GET /api/v1/entries.json?find[device]=…` → the 3 entries with `sgv`, `date`, `direction`.
4. Same POST again → still 3 entries (de-duplication on `date` + `type`).
5. Wrong secret → 401.
6. The other user's instance does **not** contain them (users separated).
7. Clean-up: delete the smoke-test entries (`DELETE /api/v1/entries?find[device]=…`, authenticated).
Optional `server/seed.sh`: post a few days of synthetic readings to look at the Nightscout chart.

**Done when:** `docker compose up -d` brings up Mongo + two user instances on the notebook (arm64); the smoke test passes for both users; the Nightscout site opens in the notebook's browser **and in the phone's browser** at `http://<notebook LAN IP>:1337` and shows mmol/L; data survives `docker compose down && docker compose up -d`; a wrong secret is rejected. No app changes in this milestone.

### M10b — App → Server Upload: Local Wi-Fi, Multi-User, Incremental (implemented 2026-12-04, end-to-end verified on the phone)
**Implementation:** package `upload/` — `UploadConfig` + `UploadSettings` (pure validation: user name, secret ≥ 12, URL normalisation; `http://` only for private hosts incl. Tailscale 100.64/10, `*.local`, `*.lan`), `UploadStore` (DataStore `upload`: config + last sync/error + `blockedConfig` fingerprint after a permanent error), `Nightscout` (pure: SHA-1, direction, entry with `yyyy-MM-dd'T'HH:mm:ss.SSSXXX`, HTTP/exception → `UploadResult`), `NightscoutUploader` (Retrofit 2.11 + kotlinx.serialization, OkHttp **without any logging interceptor**), `UploadBatch` (pure: per-reading trend from the 15 min before it in the same session; severe ⇒ skipped), `SyncWorker` (batches of 500 oldest first, mark after 2xx, in-process `Mutex`; `nudge` = expedited unique KEEP on new rows, `runNow` = REPLACE + force, periodic 15 min; backoff exponential from 30 s), `SyncStatus`/`SyncStatusText` (pure status line), `UploadRepository` (held by `LinxApp`; changing the server URL resets `uploadedAt` so everything still on the phone is re-sent). DB **v3**: `readings.uploadedAt` (null = waiting, 0 = skipped) + index; existing rows start as waiting. **Retention guard (user decision 2026-12-04: keep raw until uploaded):** with upload configured, an hour holding waiting readings is not rolled up until uploaded, hard cap 60 days (`Retention.canRollUpHour`). UI: Settings → "Server upload" card (user name, address, secret with Show/Hide, Test connection, Save, Upload now, Turn off) + status line; Glucose tab shows "<user> · Server: synced 23:42 · 0 waiting" at the bottom of the screen, under the chart/list (moved 2026-12-05). Manifest: `INTERNET`, `ACCESS_NETWORK_STATE`, `network_security_config.xml` (cleartext allowed; the app restricts it).
**Verified:** 112 unit tests; 15 on-device tests (`MigrationTest` 1→2, 2→3, 1→3; `UploadSyncTest` with a fake server: batching 500/500/234, unreachable resumes without repeats, permanent error marks nothing, severe skipped, reset, retention guard on/off); real DB migrated to v3 on the phone (735 readings waiting). **End-to-end (2026-12-04):** after Save, the whole history (771 readings, 08:23 → now) was on the notebook server within a minute — one entry per timestamp (no duplicates), single `device` "LinxLogger · <user>", directions Flat/FortyFiveUp, `None` only for the first minutes (< 5 points). Live readings then arrive ~20 s after the sensor stores them (record :38, on the server before the next :58). Pending: Doze behaviour of the expedited upload (screen off for a long time), away-from-home backlog (T2), wrong-secret error on the phone.

The app side, against the server from **M10a**. The server (**self-hosted Nightscout in Docker**) is on the **local network**, reached by an IP address (e.g. `http://192.168.1.20:1337`). The phone uploads **whatever is new since the last successful upload** whenever it can reach the server — that may be every minute at home, or after weeks away. Replaces the earlier "M10 — Data Integrity & Sync": the time offset is already the sequence number, Room's primary key and Nightscout's `date`+`type` de-duplicate, sync status is part of this milestone.

#### Users
- **User name** set in Settings (required before uploading; 1–32 chars, letters/digits/space/`_`/`-`). Stored in DataStore, shown in the app (status card) so it's clear whose phone this is.
- Sent with every entry: `"device": "LinxLogger · <user name>"`.
- **Server side, users are displayed separately:** **one Nightscout instance (Docker container) per user** (M10a), each with its own port/URL, API secret and site title = user name; the app just points at that user's URL. (Decided 2026-12-04; a shared custom server was the rejected alternative.)

#### Incremental upload ("diff since last upload")
- **Upload state per reading:** new column `uploadedAt` (nullable) on `readings` (Room migration v2 → v3). Not-uploaded = `uploadedAt IS NULL`. Replaces the earlier `pending_upload` copy table — one source of truth, and a full re-sync is just "set all to NULL".
- **Batches:** oldest first, 500 per POST (2 weeks ≈ 20 000 readings ≈ 40 requests). Rows are marked uploaded only after a 2xx.
- **Trend direction per reading** computed at upload time from the stored 15 min *before* that reading (backfilled readings get their own historical trend).
- **When:** WorkManager unique work, constraint network CONNECTED, triggered (a) when new readings are stored, (b) periodically every 15 min, (c) by an **"Upload now"** button. Server unreachable (away from home) is **not an error**: status shows "Server not reachable · 1 234 waiting since 3 Dec", retry with backoff (WorkManager exponential, start 30 s, max 5 h, plus the 15-min periodic check).
- **Retention guard:** see M9 — un-uploaded raw readings aren't downsampled (cap 180 days since 2026-12-06, was 60).
- Readings flagged **severe** are not uploaded (marked as skipped).

#### Nightscout API
- **Endpoint:** `POST {serverUrl}/api/v1/entries` — body is a JSON **array** of entries (batch upload).
- **Auth header:** `API-SECRET: <sha1 hex of the plaintext secret>` (lowercase 40-char hex). The plaintext is what the user types in Settings; only the hash goes on the wire.
- **Units:** `sgv` is **always mg/dL**, integer. Readings are already stored as raw mg/dL — send `round(mgdl)` directly. If only a mmol/L value is at hand: `sgv = round(mmol × 18.0182)`. Never send mmol/L.
- **Entry shape:**
  ```json
  {
    "type": "sgv",
    "sgv": 92,
    "date": 1764799358000,
    "dateString": "2026-12-03T23:42:38.000+01:00",
    "direction": "Flat",
    "device": "LinxLogger · Alice"
  }
  ```
  `date` = reading epoch millis (session start + time offset), `dateString` = same instant in ISO-8601.
- **Direction values** (exact strings) mapped from `Trend` (`Trend.kt`):

  | Trend | Nightscout `direction` |
  |---|---|
  | `RISING_FAST` ⇈ | `DoubleUp` |
  | `RISING` ↑ | `SingleUp` |
  | `RISING_SLOW` ↗ | `FortyFiveUp` |
  | `STEADY` → | `Flat` |
  | `FALLING_SLOW` ↘ | `FortyFiveDown` |
  | `FALLING` ↓ | `SingleDown` |
  | `FALLING_FAST` ⇊ | `DoubleDown` |
  | `UNKNOWN` ? | `None` |
- **Duplicates:** Nightscout de-duplicates on `date` + `type`, so re-sending is safe.

#### Components
| Component | Responsibility |
|---|---|
| `UploadConfig` | `serverUrl`, `apiSecret` (plaintext), `userName` in DataStore; `Flow<UploadConfig?>` (`null`/incomplete ⇒ upload disabled). Normalises the URL (trailing slash). |
| `NightscoutApi` | Retrofit: `@POST("api/v1/entries") suspend fun postEntries(@Header("API-SECRET") secretSha1: String, @Body entries: List<NightscoutEntry>): Response<Unit>`; `@GET("api/v1/status.json")` for "Test connection". DTO via kotlinx.serialization. |
| `NightscoutUploader` | Implements `GlucoseUploader`: reading → entry (mg/dL, direction, ISO date, device with user name), SHA-1 of the secret (cached per secret), POST, maps HTTP status to `UploadResult`. |
| `SyncWorker` | WorkManager `CoroutineWorker`: loops over un-uploaded batches until empty or error; marks rows uploaded. Depends only on `GlucoseUploader`. |
| Settings screen | Server URL, API secret (masked), user name, **Test connection** (✓ / error text), Save. From the main screen top bar. |
| `SyncStatus` | `StateFlow`: `lastSyncedAt`, `waitingCount` (Room `Flow<Int>` of `uploadedAt IS NULL`), `oldestWaitingAt`, `lastError`. Main screen: "Server: synced 23:42 · 0 waiting" / "Server not reachable · 1 234 waiting since 3 Dec" / "HTTP 401 — check API secret". |

#### Transport abstraction (backend must stay swappable)
```kotlin
interface GlucoseUploader {
    /** Upload a batch. Must be idempotent: re-sending the same reading is allowed. */
    suspend fun upload(readings: List<UploadItem>): UploadResult
}
sealed interface UploadResult {
    object Success : UploadResult
    data class Unreachable(val message: String) : UploadResult      // no route / timeout / DNS — normal when away from home
    data class RetryableError(val message: String) : UploadResult   // 5xx → backoff
    data class PermanentError(val message: String) : UploadResult   // 401/403 bad secret, 400 bad payload → stop until config changes
}
```

#### Rules & gotchas
- **Never log the API secret or its hash.** Log only HTTP status / error text. OkHttp logging (debug only) must redact `API-SECRET`.
- HTTP: 2xx ⇒ mark uploaded; 401/403 ⇒ `PermanentError` ("check API secret"); other 4xx ⇒ `PermanentError`; 5xx ⇒ `RetryableError`; connect failure/timeout ⇒ `Unreachable`.
- **Plain `http://` on the LAN:** the server IP is entered at runtime, so `network_security_config.xml` can't list it — cleartext must be permitted by the config, and the **app itself only accepts `http://` for private addresses** (10.x, 172.16–31.x, 192.168.x, `*.local`, `*.lan`); anything else must be `https://`. M11 moves to HTTPS.
- Upload is decoupled from BLE: the BLE side only stores readings and nudges the worker.
- New dependencies: Retrofit + OkHttp, kotlinx.serialization, WorkManager.

**Done when:** at home, readings appear in Nightscout within ~1 min; with the phone away from the server (or Wi-Fi off) the waiting count grows, and once back all readings arrive without duplicates, in batches; two users (two phones or two user names) show up separately on the server; a wrong API secret shows a clear error.

### M11 — Low / High Glucose Alarms (implemented 2026-12-05, not yet verified with a real low/high)
**Implementation:** package `alarm/` — `AlarmEvaluator.kt` (pure: `AlarmType` with defaults/limits, `AlarmRule.clamped`, `AlarmSettings`, `AlarmEvaluator.evaluate/snooze`, `AlarmText`; 23 tests in `AlarmEvaluatorTest`), `AlarmSettingsStore` (DataStore `alarms`), `AlarmNotifier` (5 channels, notifications, test alarm), `GlucoseAlarms` (process-wide in `LinxApp`; `start()`/`stop()` with `GlucoseService`; evaluates on every reading change, a 30 s ticker and the 5-min watchdog alarm for Doze; logs to the event log), `AlarmActionReceiver` (snooze / swiped away), `AlarmActivity` (full-screen urgent low over the lock screen, closes when cleared/snoozed). UI: Settings → **Alarms** card first (`ui/AlarmCard.kt`: switch, threshold and snooze steppers per alarm, Test alarm, Sound settings, warnings when notifications or full-screen alarms aren't allowed).
**Decisions made while implementing (2026-12-05):**
- **Defaults: only urgent low (< 3.0) on**, everything else off (the open proposal, adopted).
- Thresholds compared on the **displayed** value (3.9 is in range, 3.8 is low) — same as `GlucoseRange`. Limits: urgent low 2.2–3.5, low 3.0–5.5, high 8.0–22.0 (0.1 steps), signal loss 10–120 min (5-min steps); snooze 5 min steps, urgent low ≤ 15 min.
- "Fresh" = latest reading ≤ 5 min old (same as the stale grey card). Older ⇒ glucose/trend alarms **clear** (signal loss takes over); a severe reading or sensor fault ⇒ alarms **frozen** (no new alarm, no clear, no repeat). Backfilled history never alarms — only the latest readings count.
- In a row = consecutive readings ≤ 2.5 min apart, none severe. Hysteresis 0.2 mmol/L. Urgent low supersedes low (low is cleared/not raised while urgent is on).
- **Unattended alarm repeats every 5 min**; urgent low's sound also repeats continuously until touched (`FLAG_INSISTENT`). **Swiping the notification away = snooze** (no "dismiss forever" — it comes back if still out of range). No "Dismiss" button, only "Snooze N min".
- Signal loss: only while monitoring and a session is running (not after Disconnect / session end); no alarm before the first reading of a session (warm-up). In Doze it's checked by the 5-min watchdog, so it can be up to ~5 min late.
- Alarm state is in memory: after a process restart an ongoing low alarms again and a snooze is forgotten (safe direction).
- **Do Not Disturb:** `setBypassDnd(true)` is ignored for normal apps (`dumpsys`: `mBypassDnd=false`) — the user enables "Override Do Not Disturb" on the *Urgent low alarm* channel via Settings → Sound settings. `USE_FULL_SCREEN_INTENT` was granted on the Samsung (Android 15) without asking; the card shows a "Fix" link when it isn't.
**Remaining (device):** a real or provoked alarm (e.g. low threshold 5.5 while glucose is below it), with the screen off and in Doze, snooze + re-alert, full-screen over the lock screen, DND override.

Warn the user when glucose is too low or too high — **strictly secondary to the Linx app's own alarms** (it stays the primary alarm source; ours must be clearly labelled "LinxLogger" so the two are never confused).

#### Alarm types (thresholds in mmol/L, editable in Settings)
| Alarm | Default threshold | Notes |
|---|---|---|
| **Urgent low** | < 3.0 (blue band) | Loudest; alarm sound, can bypass Do Not Disturb (if the user grants it); max snooze 15 min |
| **Low** | < 3.9 (turquoise band) | Snooze 30 min default |
| **High** | > 13.0 (red band) | Snooze 1 h default — high alarms cause alarm fatigue, so the default is the very-high band, not 10.0 |
| **Signal loss** | no reading for 20 min | Optional; uses the same staleness logic as the grey card |
| Rising / falling fast | trend ⇈ / ⇊ | Optional, off by default |
- ⚠ **Open decision:** which alarms are on by default (proposal: urgent low on, the rest off until the user enables them).

#### Behaviour
- Evaluated on **every new stored reading** in the foreground service — no extra wake-ups needed: readings already arrive in Doze (F003 tick → poll) and `GlucoseService` is running.
- **Noise protection:** a threshold must be crossed by **2 consecutive readings** (urgent low: 1) before alarming; the alarm clears when the value is back past the threshold by a margin (hysteresis, e.g. 0.2 mmol/L).
- **Re-alert:** while still low/high after the snooze ends, alarm again.
- **Never on unreliable data:** stale readings, CRC failures and readings flagged **severe** (`SensorStatus.isSevere`) don't trigger glucose alarms (stale ⇒ signal-loss alarm instead).
- **Backfill:** readings older than ~10 min (fetched after a reconnect) don't trigger alarms; only the latest state does.
- **Pure logic** in `AlarmEvaluator` (input: recent readings, thresholds, snooze/ack state, now → output: which alarm to raise/clear), fully unit-tested — no Android in it.

#### Android side
- Separate notification channels per alarm type (`alarm_urgent_low` with alarm audio attributes + vibration, `alarm_low`, `alarm_high`, `alarm_signal_loss`), **importance HIGH**, independent of the silent ongoing `glucose` channel. The user can change sound/vibration per channel in system settings.
- Notification shows value, trend and age, coloured with the range colour; actions **Snooze** and **Dismiss**.
- Urgent low: full-screen intent (`USE_FULL_SCREEN_INTENT`, Android 14+ needs the user's OK) so it shows over the lock screen; optional DND bypass (`ACCESS_NOTIFICATION_POLICY`).
- Settings tab: on/off + threshold per alarm (mmol/L, 0.1 steps), snooze lengths, "Test alarm" button, link to the channel's system sound settings. Stored in DataStore.
- Alarm history (raised / snoozed / cleared) in the event log.

**Done when:** `AlarmEvaluator` tests cover thresholds, consecutive-reading rule, hysteresis, snooze/re-alert, stale/severe suppression and backfill; on the device a test alarm sounds with the screen off and in Doze, Snooze silences it for the set time, and it re-alerts if still out of range.

### ✅ M14 — Code Refactor
No behaviour change; verified by unit tests + a device run before/after.
**Progress (started 2026-12-06):** ✅ step 1 — `BleManager` split (models, `GattOpQueue`, `Racp`, debug helpers, wake locks). ✅ steps 2+3 — `Platform.kt` interfaces (Scheduler, WakeLock, BluetoothEnvironment, GattClient/GattEvents) with Android implementations in `ble/android/`; logic ported 1:1 into pure `CgmConnection` + `CgmPoller` + `SessionTracker`; `BleManager` is a facade with the old API. Small intended differences: GATT callbacks are now all handled on the main thread (stale-client check there); "poll now" only polls while Ready. 18 fake-based tests (`CgmConnectionTest`) — T4 groundwork. Verified on the phone: join, setup, resume after stored offset, 15 s empty retries, F003-tick polling. Lint baseline: 5 `NewApi` + 2 `WrongConstant` errors, ~80 warnings. ✅ step 4 — `AppContainer` (manual DI): `SensorController`, `UploadRepository`, `GlucoseAlarms` take their dependencies as constructor parameters; `AppDatabase.get`/stores are only called there; entry points use `context.container`. Verified on the phone (connect, polling, upload of a new reading). ✅ step 5 — clean-up: **lint has no errors** — `LocalDate.ofInstant` (API 34, would crash the Stats tabs on Android 8–13) replaced by `atZone(zone).toLocalDate()`; API-33 GATT writes compared with `BluetoothStatusCodes.SUCCESS`. The manifest had lost `android:icon`/`roundIcon`, `dataExtractionRules` and `fullBackupContent` in an early commit — restored (`allowBackup=false` was always set). Unused template colours removed, `mmol/L` as a string resource, KTX helpers, obsolete SDK checks removed, `BleState` objects are `data object`s (readable log). Intended lint findings suppressed in place (cleartext config, notification root background). Left on purpose: library-version / version-catalog notes and 3 `UnusedAttribute` (API 27/31 manifest attributes, harmless on 26). No Kotlin compiler warnings, no unused declarations.
**Threading rule (M14):** all app state lives on the main thread — BLE logic via `AndroidScheduler` (main `Handler`; `AndroidGattClient` hops every callback there), controller/upload/alarms in `Dispatchers.Main.immediate` scopes; Room and network run on their own dispatchers (Room suspend DAOs, WorkManager workers). Only exception: the F003 wake lock is taken on the binder thread so the CPU stays awake until the main thread handles the tick. `GattOpQueue` stays synchronised (cheap, generic).
- **Split `BleManager`** (≈ 900 lines): GATT operation queue · connection/reconnect (backoff, Bluetooth receiver, watchdog entry) · CGM session + RACP polling · record hand-off.
- **Abstract the GATT layer** behind an interface so connection logic can be unit-tested with a fake (enables T4).
- Small manual DI container (`AppContainer` in `LinxApp`) instead of construction scattered across classes.
- Consistent threading model (main-thread `Handler` vs coroutines).
- Package structure review, naming, dead code, lint warnings.
- Keep pure logic pure (`CgmParser`, `Trend`, `Reliability`, `Backfill`, retention) and tested.

### ✅ M15 — UI Review & Refactor
**Review 2026-12-06** (screenshots of every screen, 17 items agreed in order: 1–9 consistency/empty states/text → 12–13 Settings structure → 15–16 history features, 17 alongside). **✅ Items 1–9 done 2026-12-06:** one "full day" definition everywhere (= a *completed* local day with ≥ 70 % of its readings; AGP no longer counts today, "% active" removed); a period below 70 % says "Collecting data — N % of the last D days recorded, 70 % needed. Ready around <date>" (`collectingText`, date assumes recording continues); charts with < 3 daily points (`MIN_TREND_POINTS`) and the monthly GMI chart without a month show a short message instead; Variability hides SD/mean and the week card without data, GMI hides "GMI by period" without data; all Stats pages open on 14 d; AGP time-in-ranges title names its period (the Glucose card is 24 h, AGP 14 d — that was the 98 vs 97 %); event log title bar in the measurement colour; picker with back arrow + **system Back closes the picker** (it used to leave the app); title "LinxLogger"; Background running in a card; Storage text size; no-break spaces in durations/percentages; GMI table two-line headers, mg/dL column dropped.
**✅ Items 12–13 done 2026-12-06 (option B, sub-pages — chosen over A, foldable cards):** Settings = Sensor section + menu with summaries → full-screen sub-pages; sensor dot green/amber/red; event log row in plain words; "Refresh now" moved into the event log's top bar. **✅ Item 15 done 2026-12-06 (option A — 7 d / 14 d buttons on the Glucose chart, chosen over a Stats › History page):** only the 14 days of raw readings, no aggregates. **✅ Item 16 done 2026-12-06:** new Stats › **TIR** sub-tab (7/14/30/90 d, per-day bars) + retention changed to 90 d raw → hourly with TIR counts forever (DB v5, see M9). **✅ Items 10–11 done 2026-12-06:** explanations folded (`ExplainCard`), averages bars numbered 3–10. Item 14 (event log label) skipped by the user. **✅ Item 17 (code work) 2026-12-06:** shared stats helpers in `StatsCommon.kt`, glucose card / readings list / event log in their own files, one state object per tab (`ScreenState.kt`), previews with large-font variants (`Previews.kt`); lint unchanged (only version notes). **✅ Large-font check on the phone 2026-12-07** (system font 1.3×, restored to 1.0 afterwards): 24 h time-in-range card grows its fixed layout with the font up to 1.3× (capped above, labels were clipped); Stats tab labels one line without side padding, capped at 1.3× ("Variability" wrapped); AGP time-in-ranges puts the donut above the table above 1.15× (the table was too narrow); shared `perDayText` ("23 h 32 min/day", no-break spaces + word joiners, AGP and TIR); "target < 36 %", alarm trend texts ("mmol/L") and the averages legend (`FlowRow`, entries wrap whole) no longer break mid-unit; TIR per-day date labels spaced by their measured width. Also found: the GMI sufficiency ring had no visible track (`surfaceContainerHighest` = card colour) ⇒ `outlineVariant`. **M15 done 2026-12-07.** Not built (optional, useful from ~March 2027 when hourly data exists): TIR over 6/12 months or per month, chart history beyond 14 days.
- **Review first:** screenshots of every screen and state (connected, waiting, Bluetooth off, session ended, picker, battery card, settings, sync status); list problems; agree the changes with the user before implementing.
- Likely topics: navigation (e.g. Now · History · Settings), a clearer main screen, **glucose chart**, **long-range history** (90 days raw, then hourly — from M9), event log moved to a **debug screen**, user name visible, empty/error states, dark mode, large-font/accessibility, Compose previews.
- Split `MainScreen.kt` into per-screen files with a view-state per screen.

#### Glucose statistics (requested 2026-12-04)
- **Already on the Glucose tab (2026-12-05):** 24 h average and overnight average 03:00–07:00 (stand-in for fasting glucose; the most recent *completed* window), each on a 3–10 mmol/L bar with the range typical without diabetes in **green** (24 h: 5.0–5.8, night: 3.9–5.5) over the target with diabetes in **yellow** (2026-12-06; 24 h: 5.0–8.6 = mean for GMI 7 % / 154 mg/dL; night: 4.4–7.2 = ADA pre-meal 80–130 mg/dL; `Averages.*_DIABETES_TARGET`). From the DB via `RetentionDao.rawPoints` (all sessions), severe readings excluded, shown only with ≥ 70 % coverage ("not enough data yet"), recomputed on each reading + every 10 min. Pure in `stats/Averages.kt`, reused by `GlucoseStats` later. **24 h time in range on the Glucose tab (2026-12-06):** `stats/TimeInRange.kt` (pure: 4 bands on the displayed value via `GlucoseRange` — low < 3.9 (both lows merged) · mid 3.9–7.8 · mid-high 7.8–10.0 · high > 10.0 (both highs merged); severe excluded; ≥ 70 % coverage; `TirLayout.segments` min segment height, `TirLayout.spread` label positions; `TimeInRangeTest`), shown by `ui/TimeInRangeCard.kt` under the averages: vertical bar 92 dp, name + range left, % right, each level with its segment (no connector lines), bracket over mid-high + mid with the 3.9–10.0 sum. Computed in `SensorController.averages` from the same 24 h points. Meal analysis (post-meal peaks) is not possible without meal times.
- **TIR graph:** stacked bar per period — very low < 3.0 · low 3.0–3.9 · **in range 3.9–10.0** · high 10.0–13.9 · very high > 13.9 mmol/L (international consensus, same bands as the server's reports; app colours from `GlucoseRange`). Periods: 24 h, 7, 14, 30, 90 days, plus a per-day bar chart to see trends. Show % and hours/day; targets as reference (TIR > 70 %, TBR < 4 %, < 3.0 below 1 %, TAR < 25 %).
- **Long-term value — estimated HbA1c as GMI** (Glucose Management Indicator, from the mean glucose): `GMI % = 3.31 + 0.02392 × mean mg/dL`; in mmol/mol = `12.71 + 4.70587 × mean mmol/L`. Show both units, the period (default 14 and 90 days), plus mean, SD and CV (target CV ≤ 36 %). Only show GMI with **≥ 14 days and ≥ 70 % coverage** ("not enough data yet" otherwise). Label it clearly as an estimate, not a lab HbA1c.
- **Variability tab (implemented 2026-12-06):** CV = SD ÷ mean × 100, traffic light on the displayed value: green < 36 %, yellow 36–40 %, red > 40 % (`CvGood/CvBorderline/CvHigh`). SD needs Σ²: **DB v4** adds `sumSqMgdl` (Σ mg/dL², nullable) to `readings_hourly`/`readings_daily`; `Retention.aggregate` fills it, `merge` adds it (null if either side unknown); aggregates from before v4 = NULL and are left out of SD/CV. Raw readings are grouped per UTC hour in SQL (`RetentionDao.rawHourMoments`, severe excluded via `SensorStatus.SEVERE_STATUS_BITS`), plus `hourlyMoments`/`dailyMoments`. Population SD. Periods = rolling windows ending now; a period/week/day/rolling-7 value only with ≥ 70 % coverage; GMI shown for ≥ 14 days. Trend = completed local days (DST days counted with their real length). Recomputed on start + every 10 min (`SensorController.variability`). Real DB migrated v3 → v4 on the phone 2026-12-06 (history intact, polling resumed); `MigrationTest` v3→v4 and v1→v4 pass on the device.
- **GMI tab (implemented 2026-12-06):** same data as the Variability tab (`VariabilityData`: `periods`, `DayCv.meanMmol`/`rolling14Mmol`, `months` = `MonthGmi` per calendar month, `coveredDays90`). GMI colours on the displayed value via `gmiBand` (green < 7.0, yellow 7.0–8.0, red > 8.0; reuses `CvGood/CvBorderline/CvHigh`). mmol/mol: from the mean (`12.71 + 4.70587 × mmol/L`) for the measured value, `10.929 × (GMI − 2.15)` for the table (≤ 0.1 apart). A month shows a GMI only with ≥ 14 covered days (≥ 70 % of its readings); the running month counts completed days and is faded. Buckets are loaded from the earlier of trend start − 14 days and 12 months back (`Variability.loadFrom`). Hourly aggregates before DB v4 would lack Σ² and are skipped — none exist (the daily level was dropped in v5; first hourly roll-up early March 2027).
- **AGP tab (implemented 2026-12-06):** `stats/Agp.kt` over **raw readings only** (percentiles need every reading) — `SensorController.agp` loads 90 days of `rawPoints` and computes 14/30/90 d every 10 min. Raw readings are kept 90 days (since 2026-12-06), so all three periods use every reading; "reliable" = ≥ 14 covered days (consensus), otherwise shown with a "Preliminary" note. TIR here uses the **five consensus bands** (very high > 13.9, so it differs from the card's 13.0 alarming red) with colours `TirVeryHigh…TirVeryLow`; AGP bands `AgpMedian`/`AgpBand`; zones `NightZone`/`MealZone`.
- **TIR tab (implemented 2026-12-06, M15 item 16):** Stats sub-tab after AGP (the Glucose page's 24 h TIR card stays). `stats/DailyTir.kt` over the raw readings from the same 90-day load as AGP (`SensorController.rawStats` → `agp` + `tir`, every 10 min): five consensus `TirBand`s (same as AGP's donut), periods 7/14/30/90 = calendar days incl. today (so the totals equal the bars), per-day `DayTir` with coverage; < 70 % coverage ⇒ `collectingText`. The hourly aggregates now carry the band counts (DB v5), so periods longer than 90 days (e.g. 6/12 months, per month) can be added later without losing accuracy — not built yet.
- Pure `GlucoseStats` (bands, %, mean, SD, CV, GMI, coverage) over raw rows + aggregates, unit-tested (band boundaries on the displayed value like `GlucoseRange`, weighting, coverage, period edges, DST days).

### M12a — App → InfluxDB Upload + Local Test Stack + `setup.sh`
Server plan MS1–MS3 (option A, decided 2026-12-05). The app writes straight into InfluxDB; tested on the **notebook** with a local copy of the NAS stack.

**Local test stack** — `server/influx/docker-compose.local.yml`: `influxdb:2.8` (port 8086, data volume, first-start setup via `DOCKER_INFLUXDB_INIT_*`: org, admin user, admin token from `.env`) + `grafana/grafana:10.0.3` (port 3000, provisioning folder bind-mounted from the repo exactly as on the NAS). Only for testing — on the NAS the existing containers are used. First check: both image tags exist for arm64 (notebook) and the NAS's CPU (amd64/arm64).

**App — `InfluxUploader`** (implements `GlucoseUploader`, next to `NightscoutUploader`):
- `POST {url}/api/v2/write?org=<org>&bucket=<bucket>&precision=ms`, header `Authorization: Token <write token>`, body **line protocol**, batches of 500 (same `SyncWorker`, `UploadBatch`, retention guard, status line).
- Point: `glucose,user=<user name> sgv_mgdl=92i,mmol=5.1,direction="Flat",status=0i,warning=0i 1764799358000` — mmol rounded to 1 decimal like the display, direction strings as in M10b. Severe readings skipped as in M10b. Escape spaces/commas in the `user` tag.
- **Idempotent:** same measurement + tags + timestamp ⇒ InfluxDB overwrites ⇒ re-sending is safe (no duplicates).
- Results: 204 ⇒ success; 401/403 ⇒ permanent ("check token"); 404 (org/bucket not found) ⇒ permanent; 400 (bad line protocol) ⇒ permanent; 413 ⇒ halve the batch; 429/5xx ⇒ retryable; connect failure/timeout ⇒ unreachable.
- **Settings:** "Server type: InfluxDB / Nightscout". InfluxDB fields: URL, organisation, bucket, write token (masked, Show/Hide), user name. **Test connection:** to verify which request proves the token works with a write-only token (e.g. empty write / `GET /api/v2/buckets` is not allowed) — decide during implementation. Changing type, URL, org or bucket resets `uploadedAt` (re-send everything still on the phone). Same rules as M10b: `http://` only for private hosts, **never log the token**, no HTTP logging interceptor. Stored in DataStore (excluded from backup).
- Pure parts unit-tested (line protocol formatting/escaping, result mapping, config validation); `UploadSyncTest` extended with a fake InfluxDB.

**InfluxDB layout:** one bucket `linxlogger` (retention: forever — ~525 k points/user/year, tiny), tag `user`; **one write-only token per phone** (bucket-scoped, revocable individually) and **one read token for Grafana**. A phone's token can technically write other users' tag — acceptable for a family setup; per-user buckets are the stricter alternative if ever needed.

**Grafana:** provisioned Flux datasource (URL, org, bucket, read token via env interpolation, never hard-coded) + dashboard provider + `linxlogger.json` built for **10.0.3** (user variable; current value in mmol/L with the range colours; 24 h with the 3.9–10.0 band; TIR/TAR/TBR stacked bars over 1/7/14/30/90 days; mean, SD, CV, **GMI** with ≥ 14 days / ≥ 70 % coverage — the formulas from M15).

**`setup.sh`** (idempotent, `bash` only — DSM has no Python, `set -euo pipefail`, never prints secrets):
1. Check tools (`curl`, `jq`/fallback) and `.env` (required vars).
2. InfluxDB via its **HTTP API** with the admin token (works the same for the local container and the NAS, no `docker exec`): bucket if missing, write token per user from `USERS=…`, Grafana read token; created tokens written back to `.env` and reused on re-runs.
3. Copy datasource/dashboard provisioning into `GRAFANA_PROVISIONING_DIR` (local: repo bind mount; NAS: the existing Grafana's folder) → restart the Grafana container (`GRAFANA_CONTAINER`) → wait for `/api/health`.
4. Smoke test: write a test point with a user's token, read it back with the read token, delete it; wrong token ⇒ 401.
5. Print what to enter on each phone (URL, org, bucket, which token variable) — not the token itself unless asked (`--show-tokens`).

**Done when (MS3):** on the notebook, `docker compose -f docker-compose.local.yml up -d` + `./setup.sh` brings up InfluxDB/Grafana with the bucket, tokens, datasource and dashboard from nothing; the phone uploads to the local InfluxDB (history + live readings, ~1 min latency, no duplicates after a re-sync); the Grafana dashboard shows them in mmol/L; a backlog with old timestamps arrives; wrong token ⇒ clear error on the phone; `setup.sh` a second time changes nothing; switching the app back to Nightscout still works.

### M12b — Deploy to the Synology NAS
Server plan MS4. Same repo, same `setup.sh`, Synology values in `.env` — **no new containers**, only configuration in the existing InfluxDB 2.8 + Grafana 10.0.3.
- **Check first:** InfluxDB/Grafana container names, the Grafana provisioning folder path on the NAS, an InfluxDB admin (all-access) token, the Grafana restart policy.
- **Run via SSH** (`git clone` into `/volume1/docker/linxlogger`, fill `.env`, `./setup.sh`).
- **Data migration:** none needed from InfluxDB on the notebook — point each phone at the NAS (URL + token); changing the URL re-sends everything still on the phone (up to 90 days raw / 180 if not uploaded). Optional: `influx backup` on the notebook → `influx restore --bucket` on the NAS to keep test history.
- **Address:** DHCP reservation for the NAS; phones use `http://<nas-ip>:8086`.
- **Backup:** scheduled `influx backup` (Task Scheduler running `backup.sh`) into a Hyper Backup folder + the `.env` stored safely outside the NAS (admin token, created tokens).
- **Done when:** all phones upload to the NAS, the Grafana dashboard on the NAS shows them, a NAS reboot brings everything back by itself, and a **disaster-recovery drill** works (delete the bucket/tokens/provisioning → `setup.sh` + `influx restore` → data and dashboard back, phones only need the new token).

### M13 — Remote Server Access via Tailscale
Server plan MS5. Upload from anywhere, not only at home: the server joins a **Tailscale** tailnet, the phone runs the **Tailscale Android app** (VPN). The phone is behind **double NAT** — fine for Tailscale (outbound connections only; direct path via NAT traversal, DERP relay as fallback), no port forwarding on the router.
- Server: the **Synology NAS** from M12b — Tailscale package from the Synology Package Center; **`tailscale serve`** exposes InfluxDB (8086) as `https://<machine>.<tailnet>.ts.net` (Nightscout instead, if that target is used) with a real certificate (no self-signed certs, no open ports). Check that `serve`/HTTPS certificates work on DSM; fallback: Synology reverse proxy with the `tailscale cert` certificate.
- App: no Tailscale code — the user just enters the `ts.net` URL. With HTTPS, the cleartext exception from M10b is only needed for LAN fallback.
- Optional: a second "LAN URL" fallback (try Tailscale, then LAN), and a "Wi-Fi only" switch to save mobile data.
- Notes: Android allows **one VPN at a time** (conflicts with other VPN apps); Tailscale must stay allowed in the background; MagicDNS must be on for `ts.net` names.
- Grafana can be exposed the same way (`tailscale serve` on another port/path) to view dashboards away from home.
- **Done when (MS5):** away from home on mobile data (double NAT), readings arrive in InfluxDB/Grafana within ~1 min; with Tailscale off, readings wait and arrive after it's turned on again.

### M17 — Long Pause / Stopped Using the Sensor (implemented 2026-12-07, not yet verified on device)
**Implemented (user decisions 2026-12-07, these override the plan below):** threshold **7 days**, configurable in **Settings › Pause without sensor** (1–30 days, `DeviceStore.pauseAfterDays`); **no notification while paused**; **no automatic wake-up from the background** — monitoring resumes when the user **opens the app** after the Linx app has connected a usable sensor (no ACL manifest receiver, no daily check); **no "Stop using LinxLogger" and no "Delete all data"**.
- Pure `device/IdlePolicy.kt` (`IdlePolicyTest`): `lastSeen` = newest of the last stored reading (`ReadingDao.latestEpochMillis`) and the session end; `shouldPause` only in `SessionEnded` / `WaitingForSensor` with a known last-seen time ≥ N days ago; `resumeWith` = a LinX sensor the Linx app is connected to that differs from the saved one, or the saved one if connected and its session hasn't ended.
- `SensorController`: the 30 s loop (while `SessionEnded`/`WaitingForSensor`) also runs `checkIdle` ⇒ log line, `ble.disconnect()` (no joins, no timers), `DeviceStore.pausedSince` = last seen. `tryResume()` (from `MainViewModel.autoStartOnce` on launch and every 30 s while the UI is STARTED via `repeatOnLifecycle` in `MainScreen`) ⇒ clears the pause, saves the sensor, connects; the ViewModel starts the service. `start()` (Connect), `selectDevice()` (picker) and `stop()` (Disconnect) clear the pause.
- `GlucoseService` stops itself (watchdog cancelled, alarms stopped, notification gone) as soon as `pausedSince` is set; `BootReceiver` and the watchdog's cold-start path use `shouldRunInBackground()` (monitoring on **and** not paused). `UploadRepository` keeps the 15-min periodic upload while paused only until nothing is waiting (`SyncWorker.cancelPeriodic`), re-schedules when unpaused. The daily retention worker keeps running.
- UI: Glucose tab hint "Paused — no sensor since 10 Dec. Resumes when you open the app …" (grey, not an error); Settings › Sensor status "Paused — no sensor since …" with a grey dot, explanation, button "Choose sensor"; menu row "Pause without sensor" with summary (`SettingsSummary.pause`) → `PauseCard` (stepper, reuses the alarm `Stepper`).
- **Checked on the phone 2026-12-07:** normal monitoring unaffected after the install (readings, upload, service), the Settings row and page show, the stepper saves (7 → 8 → 7 days) and the summary follows.
- **To verify on the phone:** set the threshold to 1 day after the current sensor ends (10 Dec 18:07) ⇒ paused ~11 Dec 18:07 (`dumpsys activity services`, `dumpsys alarm`, `dumpsys jobscheduler` clean, no notification); then a new sensor + opening the app ⇒ resumes. A reboot while paused must not start the service.

**Original plan (2026-12-07):**
What should happen when the user stops wearing a Linx sensor for days, weeks — or for good — instead of changing it right away.

**Today (checked in the code 2026-12-07):** after a session ends the app shows `SessionEnded` and then **stays fully active forever**: foreground service + ongoing notification "Sensor session ended — insert a new sensor", the 5-min watchdog alarm, a sensor-change check every 30 s (`SensorController.checkForSensorChange`, bonded list only, no scan), the 15-min upload safety net and the daily retention job. Signal-loss alarms are already off in `SessionEnded`. The glucose card and title bar show the last value in grey indefinitely; Stats pages say "Collecting data — ready around …" with dates that keep moving. A new sensor connected by the Linx app is picked up automatically (M5) — that part works.

**Goal:** a quiet, battery-free **paused** state that resumes by itself when a new sensor appears, and a clean way to stop for good.
- **States** (pure `IdlePolicy`, unit-tested): *active* → *between sensors* (session ended or no link, < threshold — normal change, current behaviour) → *paused* (no session and no reading for ≥ threshold, e.g. 24 h) → *stopped* (user chose it).
- **Paused:** stop the foreground service, remove the ongoing notification, cancel the watchdog, stop the 30 s check and the periodic upload once everything is uploaded. Post **one** quiet notification "LinxLogger paused — no sensor since 10 Dec; resumes when the Linx app connects a new sensor" (or none — to decide). No alarms.
- **Automatic resume:** a manifest receiver for `BluetoothDevice.ACTION_ACL_CONNECTED` (on Android's implicit-broadcast exemption list — **verify on the Samsung**) wakes the app when the Linx app connects a LinX sensor ⇒ run `DeviceSelection.choose` ⇒ start the service and join (join-only rule unchanged). Fallback: a daily WorkManager check + `BOOT_COMPLETED` + opening the app.
- **UI while paused:** Glucose tab says "No sensor since 10 Dec — paused" with the last reading and its date (no grey "current" value, burgundy title bar); Stats keep showing the stored history, the "collecting data" text says "No readings since …" instead of a moving ready date; Settings › Sensor shows "Paused" (grey dot) + "Resume now".
- **Stop for good** (Settings): "Stop using LinxLogger" = stop + no auto-resume (like Disconnect today, plus the receiver ignored); offer **CSV export first** (M16) and an optional **"Delete all data on this phone"** (database, settings, upload config — confirmation, cannot be undone; server data is not touched and the text says so).
- **Data while paused:** everything is kept; retention keeps running from the daily worker (raw → hourly after 90 days), so the history never disappears. Pending uploads are finished first.
- **Edge cases:** Linx app uninstalled or another CGM brand ⇒ simply stays paused; a new sensor that is not bonded yet ⇒ the Linx app bonds it, ACL arrives, resume works as usual; the phone changes time zone during the pause; a pause longer than the 90-day raw window (first poll after resume only backfills the new session).
- **Open decisions:** the pause threshold (24 h / 3 days?), one notification or none, whether "Delete all data" is wanted, whether paused should be reachable by hand ("Pause monitoring" in Settings).
- **Tests:** `IdlePolicy` unit tests (thresholds, resume, stop); fake-based tests in `CgmConnectionTest` style for pause → resume; on the device: the real session end of the current sensor (10 Dec 18:07) with the new sensor inserted later, ACL receiver while the app process is dead.
- **Done when:** after the threshold without a sensor there is no foreground service, no ongoing notification and no periodic wake-up (`dumpsys alarm` / `dumpsys jobscheduler` clean); inserting a new sensor resumes monitoring within ~1 min without opening the app; "Stop for good" stays stopped across reboots; "Delete all data" leaves an empty app.

### M18 — Daily Export: InfluxDB → Google Sheets (planned 2026-12-07, user's spec, not started)
A small Docker service that every night reads **yesterday's** readings from InfluxDB and appends them to a **Google Sheet** via a **Service Account** (never OAuth). Server-side only — no app changes.

**Spec (as given by the user):**
- **Container:** Python 3.11, cron inside, runs **00:05** every night for the previous complete local day. Part of the docker-compose stack as service `glucose-exporter` (build `./export/`, `restart: unless-stopped`, volumes `./export/credentials:/app/credentials` and `./export/retry:/export/retry`, `env_file`, `depends_on: influxdb`). Libraries: `google-auth`, `google-api-python-client`, `influxdb-client`, `pytz`.
- **Files:** `export/Dockerfile`, `export/export.py`, `export/requirements.txt`, `export/credentials/service-account.json` (**git-ignored**, provided by the user).
- **Config (env):** `INFLUXDB_URL` (`http://influxdb:8086`), `INFLUXDB_TOKEN`, `INFLUXDB_ORG`, `INFLUXDB_BUCKET`, `GOOGLE_SHEET_ID`, `TIMEZONE=Europe/Budapest`.
- **Query:** all readings of yesterday 00:00:00–23:59:59 local time: timestamp, glucose in mmol/L, direction.
- **Per row:** 15-min delta = current − reading 15 min earlier; null at the start of the day or when that reading is missing.
- **Sheets:** one tab per month `YYYY-MM` (created when missing) with `timestamp | glucose_mmol | direction | delta_15min`; tab `Summary`, one row per day: `date | avg_glucose | tir_pct | tbr_pct | tar_pct | gmi | cv_pct | reading_count | notes`.
- **Missing data:** gap ⇒ a row with glucose null, direction `Missing`, delta null; low coverage ⇒ notes `LOW COVERAGE: X readings`.
- **Failures:** InfluxDB unreachable ⇒ log, write nothing, retry once after 5 min. Sheets unreachable ⇒ log, save the day as JSON in `/export/retry/`; the next run uploads pending files first. Day already in the sheet ⇒ skip, log "already exported".
- **Logging:** stdout, every run (time, readings, gaps, success/failure) + one summary line, e.g. `Export complete: 1 437 readings, 3 gaps, TIR 74%, GMI 6.4%`.

**Points to settle before starting (differences to the rest of the project, noted 2026-12-07):**
1. **Reading interval:** the spec assumes **5-min** readings (288/day, gap > 10 min, < 230 = low coverage). Linx stores **one per minute** ⇒ 1 440/day. Proposal: gap = more than 2 min between readings (one `Missing` row per gap, like the app's "N min missing" rows), low coverage = < 70 % = < 1 008 readings (the app's rule everywhere) — or 80 % = 1 152 as in the spec. Alternative: export 5-min averages to keep the sheet small (see 2).
2. **Sheet size:** 1 440 rows × 4 columns ≈ 180 k cells per month tab ≈ 2.1 M cells/year; Google Sheets allows **10 M cells per spreadsheet** ⇒ full ~4½ years. Options: one spreadsheet per year (`GOOGLE_SHEET_ID` per year or created by the service), or 5-min rows (≈ 0.4 M cells/year).
3. **Late uploads:** the phone uploads when it can reach the server (away from home / Tailscale off ⇒ a backlog arrives later). Exporting at 00:05 and then skipping "already exported" days would freeze incomplete days. Proposal: each run also re-checks the last 7 days and rewrites a day's rows + summary when InfluxDB now holds more readings than were exported (the summary row keeps the exported count, so this is cheap).
4. **Bucket / schema:** the spec says bucket `nightscout`; M12a plans bucket `linxlogger`, measurement `glucose`, tag `user`, fields `sgv_mgdl`, `mmol`, `direction`. The exporter should read that schema (bucket configurable anyway). **Several users:** one spreadsheet per user (`USERS` + `GOOGLE_SHEET_ID_<user>`) or a `user` column — to decide.
5. **Same maths as the app:** TIR/TBR/TAR on the **displayed** value with 3.9–10.0 (TBR < 3.9, TAR > 10.0), GMI = 3.31 + 0.02392 × mean mg/dL, CV = SD ÷ mean (population SD), 15-min delta with the app's 13–17 min window on displayed values (`GlucoseDelta`), severe readings left out — so the sheet matches the app's numbers. Unit tests with the same boundary cases as `AgpTest` / `GlucoseDeltaTest`.
6. **"No new containers on the NAS"** (server decision 2026-12-05) — this milestone adds one small container (the user's own request ⇒ an intentional exception; record it there). Paths: the repo's stack lives in `server/influx/` (`.env`, not `nightscout.env`) ⇒ `server/influx/export/`, same `.env` with the new variables, `setup.sh` checks that the credentials file exists. `pytz` could be the standard `zoneinfo` instead (Python 3.11) — keep `pytz` if preferred.
7. **Privacy:** health data leaves the home network to Google — the user's choice; the sheet is shared only with the service account's e-mail; `GOOGLE_SHEET_ID` and the JSON key stay in git-ignored files; never log the token, the key or the sheet ID; the repo is public.
8. **Local test:** against the M12a local InfluxDB with synthetic data (seed script) and a separate test spreadsheet; pure parts (`day_rows`, gaps, delta, summary, dedup) tested without Google (pytest), the Sheets client behind a small interface with a fake.

**Done when:** on the notebook stack the container exports yesterday into the test sheet at 00:05 (and on demand: `docker compose run --rm glucose-exporter --date 2026-12-06`); a second run adds nothing; Sheets down ⇒ a retry file that the next run uploads; InfluxDB down ⇒ nothing written, one retry; a late backlog updates the day (if 3 is accepted); summary numbers equal the app's for the same day; then the same on the NAS (M12b).

### M16 — Extras
CSV export (raw + aggregates); optional mg/dL display (default stays mmol/L). (Alarms moved to M11.)

### T — Testing Track (independent, run any time)
Goal: prove the app copes with failures. Record every run in the **test log** below (date, result, notes). Tests that disturb the Linx app (Bluetooth toggle, forced Doze) need the user's OK first.

**T1 — Device reliability (manual, available now)**
| Test | How |
|---|---|
| Sensor out of range | walk ≥ 15 m away for a few minutes (phone can stay on USB); expect reconnect + backfill |
| Bluetooth off/on | ⚠ ask first — also disconnects the Linx app briefly |
| Phone reboot | reboot; expect service restart, history visible, backfill |
| Real overnight Doze | unplugged, stationary night; check the log for gaps next morning |
| Linx app force-stopped | no F003 ticks; expect timer/watchdog-driven polling |
| App killed | `run-as … kill`; expect sticky restart or watchdog restart |
| Session end / sensor change | at the end of a sensor session; expect "session ended", then auto-switch |
| Permissions revoked | Bluetooth / notifications revoked while running |

**T2 — Upload & server (server-only tests after M10a, the rest after M10b/M12a/M12b/M13)**: server down (notebook asleep), server moved to the NAS (no gap, no duplicates), InfluxDB down and catching up, disaster-recovery drill (`setup.sh` + `influx restore`), switching InfluxDB ⇄ Nightscout, Wi-Fi off, wrong URL, wrong secret, weeks-long backlog (synthetic data), duplicates after re-sync, two users, DST/timezone change, Tailscale off.

**T3 — Data (after M9)**: retention boundaries, DST days, Room migrations (`MigrationTestHelper`), large DB performance.

**T4 — Automated BLE failure tests (after M14)**: with a fake GATT layer — GATT 133, disconnect mid-poll, RACP busy (`0xFE`), RACP timeout, CRC failures, session change, Bluetooth off during setup.

**T5 — Alarms (after M11)**: urgent low with the screen off / in Doze / in Do Not Disturb, snooze and re-alert, signal-loss alarm when walking out of range, no alarm on backfilled or stale data, alarm while the Linx app also alarms (no confusion).

#### Test log
| Date | Test | Result |
|---|---|---|
| 2026-12-04 | Forced deep Doze, 6 min | ✅ 6/6 readings |
| 2026-12-04 | App killed (repeatedly) | ✅ watchdog restarted in 0.3 s |
| 2026-12-04 | Force-stop (instrumented test run) | ✅ watchdog restart after 7½ min, 8 readings backfilled |
| 2026-12-04 | Real signal drop (reason 0x08), old autoConnect | ❌ our app re-made the link first, Linx app "signal lost" 16 min ⇒ fixed: join-only |
| 2026-12-04 | Join-only: app start while the Linx app is connected | ✅ joined the existing link in 30 ms, 4 readings backfilled |
| 2026-12-05 | Phone reboot | ✅ app started by itself after boot (`BootReceiver`) |
| — | Join-only: next real signal drop | ⏳ expect: Linx app reconnects first, we join ~2 s later |

## Current Status
M1–M3 done. M4/M5 verified on device except link loss, Bluetooth toggle and sensor change. M6 done: runs in the background with an ongoing notification, restarts after boot/update. M7 done: allowlisted, survives forced Doze. M8: readings persisted in Room, restart resumes from the DB. M9: retention implemented (14 d raw → hourly → daily), DB v2 migrated on the phone. M10a: home server (Nightscout per user in Docker on the notebook) running and smoke-tested. M10b: upload implemented and verified end to end (history + live readings on the notebook server), DB v3. M11: alarms implemented (urgent low on by default), installed on the phone, not yet tested with a real/provoked alarm; 135 unit tests + 15 on-device tests pass. M14 (refactor) done 2026-12-06: BLE logic pure + fake-tested, `AppContainer`, lint without errors. M15 (UI review) done 2026-12-07. Next milestone in the agreed order: M12a — **only when the user asks**. Order (2026-12-05): M11 → M14 → M15 → M12a → M12b → M13 → M16; M17 (long pause / stopped using) implemented 2026-12-07, device verification pending. Decided 2026-12-05 (option A): the app uploads **directly to the user's existing InfluxDB 2.8 + Grafana 10.0.3** (M12a, tested locally with a docker-compose of the same versions + `setup.sh`), Nightscout (M10a/M10b) stays as an optional target; then the NAS (M12b, no new containers) and Tailscale (M13).
