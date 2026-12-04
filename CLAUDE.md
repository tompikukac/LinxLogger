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
- **Units: always display mmol/L** (1 decimal). The CGM reports mg/dL; convert with `mg/dL ÷ 18.0182` (`MGDL_PER_MMOL` in `CgmParser.kt`). Store/transmit raw mg/dL internally, convert only for display.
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

### BLE chip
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

**No trend field** → trend is computed client-side (`Trend.kt`: least-squares slope over last 15 min; thresholds ≈ 1/2/3 mg/dL/min).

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
1. Connect (autoConnect) → discover services.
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
├── local.properties.example       # committed template
├── local.properties               # git-ignored, contains real MAC
├── build.gradle.kts               # root, plugin declarations only
├── app/
│   ├── build.gradle.kts           # app config + BuildConfig injection
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml    # BLE permissions
│       │   └── java/com/example/linxlogger/
│       │       ├── LinxApp.kt         # Application; holds SensorController
│       │       ├── SensorController.kt # process-wide owner: BLE, device selection, sensor-change watch
│       │       ├── MainActivity.kt    # permissions (BT + notifications), setContent
│       │       ├── MainViewModel.kt   # thin UI layer over SensorController
│       │       ├── ble/
│       │       │   ├── BleConstants.kt    # all UUIDs as constants
│       │       │   ├── BleManager.kt      # GATT op queue, adaptive RACP polling, record sink, state flows
│       │       │   ├── CgmParser.kt       # pure Kotlin: 2AA7/2AAA/2AA9/2AAB parsing, SFLOAT, CRC, status bits, gaps
│       │       │   ├── Reliability.kt     # pure: ReconnectBackoff, LinkDiagnosis (temporary loss vs session over)
│       │       │   ├── Backfill.kt        # pure: RACP start offset (resume / initial 3 h / 24 h cap)
│       │       │   └── Trend.kt           # trend arrow from recent readings
│       │       ├── data/
│       │       │   ├── AppDatabase.kt     # Room DB v1, schema exported to app/schemas/
│       │       │   ├── ReadingEntity.kt   # readings table, PK (session start, time offset)
│       │       │   └── ReadingDao.kt      # insert-ignore, observe session, max offset
│       │       ├── device/
│       │       │   ├── DeviceScanner.kt   # bonded + connected + scan → candidates
│       │       │   ├── DeviceSelection.kt # pure auto-selection logic (unit-tested)
│       │       │   └── DeviceStore.kt     # DataStore persistence of the chosen sensor
│       │       ├── power/
│       │       │   ├── PowerAdvice.kt         # pure: vendor detection + steps
│       │       │   └── PowerSettings.kt       # status + intents to fix it
│       │       ├── service/
│       │       │   ├── GlucoseService.kt      # foreground service + ongoing notification
│       │       │   ├── WatchdogAlarm.kt       # Doze-safe 5-min watchdog alarm + receiver
│       │       │   ├── NotificationContent.kt # pure notification text builder
│       │       │   └── BootReceiver.kt        # restart after boot / app update
│       │       └── ui/
│       │           ├── DevicePicker.kt  # sensor picker screen
│       │           ├── PowerCard.kt     # background-running status + fixes
│       │           └── MainScreen.kt  # Compose UI: status + sensor day, glucose card (mmol/L, trend, warnings), history with gaps, event log
│       └── test/java/com/example/linxlogger/
│           ├── CgmParserTest.kt       # parser + trend tests with real captured bytes
│           ├── DeviceSelectionTest.kt # auto-selection rules
│           ├── ReliabilityTest.kt     # backoff + loss classification
│           ├── NotificationContentTest.kt # notification text
│           ├── PowerAdviceTest.kt     # vendor detection + battery steps
│           └── PersistenceTest.kt     # backfill offsets + entity mapping
│       └── androidTest/…/ReadingDaoTest.kt # Room DAO on device (in-memory DB)
```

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
- Auto-reconnect: on unexpected link loss state → `WaitingForSensor`, the GATT client stays open (autoConnect reconnects), history kept, first poll after reconnect backfills the gap. Fresh-connect fallback with backoff — see M5.

Remaining: verify auto-reconnect on device (walk out of range), verify sensor-change auto-switch at the next sensor change (current sensor ends 2026-12-10 18:07).

### M5 — Reliability & Reconnection (implemented, not yet verified on device)
Pure logic in `ble/Reliability.kt` (unit-tested in `ReliabilityTest.kt`); wiring in `BleManager` + `MainViewModel`.

**Connection states** (`BleState`): `Connecting → DiscoveringServices → Connected → Ready`; on trouble `WaitingForSensor(attempt, nextRetryAt)`, `BluetoothOff`, `SessionEnded(stoppedEarly, endedAt)`, `Error` (permanent only, e.g. CGM service missing — never auto-retried), `Disconnected` (user).

- **Exponential backoff** (`ReconnectBackoff`): every `openGatt` arms a watchdog; if not `Ready` by then ⇒ close + fresh `connectGatt(autoConnect=true)`. Delays 15 s, 30 s, 1 min, 2 min, 4 min, then 5 min cap, ±20 % jitter. Reset on `Ready`. autoConnect stays pending between attempts, so a sensor coming back in range reconnects immediately regardless of the backoff.
- **GATT error 133** on disconnect ⇒ the pending connection is dead: close and reopen after 1 s.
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
- Notification text is built by the pure `NotificationContentBuilder` (unit-tested): title `5.6 mmol/L →`; when the reading is > 5 min old the arrow is dropped and the text says "last reading N min ago"; otherwise status text ("Sensor out of reach — reconnecting", "Bluetooth is off", "Sensor session ended — insert a new sensor"). A 30 s ticker refreshes the age.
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

### M8 — Local Database (Room) (implemented, verified on device except reboot)
- **Room** (`data/`): `AppDatabase` v1 (`linxlogger.db`), table `readings`, **composite PK (sessionStartMillis, timeOffsetMin)**, index on `epochMillis`. Columns: raw `mgdl`, status/calTemp/warning octets, `epochMillis`, `sensorMac`, `receivedAtMillis`. Insert = `OnConflictStrategy.IGNORE` (records are immutable; backfill overlap is a no-op). KSP `2.0.21-1.0.28`, Room 2.6.1.
- **Schemas exported** to `app/schemas/` (committed). M9 adds a table ⇒ bump version + write a `Migration`. **Never `fallbackToDestructiveMigration`** — it would wipe the glucose history.
- **Data flow:** `BleManager` keeps no history any more. It passes CRC-valid records to `recordSink` → `SensorController` inserts them. The UI and the notification read `SensorController.readings` back from Room (last 24 h of the displayed session, window slides every 10 min). History is visible before the sensor reconnects (the newest stored session is shown at once).
- **Resume instead of re-download:** when the session start is known (and nothing is in memory), `BleManager` asks `storedOffsetLookup` (→ `ReadingDao.maxOffset`) and **defers polling until it answers** (timeout 10 s) — otherwise the first poll could fetch only 3 h and leave an older gap unfilled for good; `Backfill.from()` (pure, tested) requests `≥ lastKnown + 1`, capped at 24 h (`MAX_MIN = 1440`); with no history `≥ current − 179`.
- New session ⇒ no clearing; old readings stay in the DB under their own session key.
- Verified: force-stop + restart ⇒ "Resuming after stored offset 12556", RACP `≥ 12557`, no re-download; DAO tests pass on device (`ReadingDaoTest`, in-memory DB: `am instrument -w -e class com.example.linxlogger.ReadingDaoTest com.example.linxlogger.test/androidx.test.runner.AndroidJUnitRunner` after installing the androidTest APK). **Running instrumented tests force-stops the app** ("finished inst") — reopen it afterwards (or the watchdog brings it back within ~5–9 min).
- Not verified: actual phone reboot. No retention/pruning yet (~1 440 rows/day ≈ 0.2 MB/day — negligible).

### M9 — Data Sending Layer (Nightscout)
Upload every reading to a **self-hosted Nightscout** instance (running in Docker). Depends on **M8** (Room is needed for the retry queue).

#### Nightscout API
- **Endpoint:** `POST {serverUrl}/api/v1/entries` — body is a JSON **array** of entries (batch upload).
- **Auth header:** `API-SECRET: <sha1 hex of the plaintext secret>` (lowercase 40-char hex). The plaintext is what the user types in Settings; only the hash goes on the wire.
- **Units:** `sgv` is **always mg/dL**, integer. Readings are already stored as raw mg/dL (`CgmRecord.mgdl`) — send `round(mgdl)` directly. If only a mmol/L value is at hand: `sgv = round(mmol × 18.0182)`. Never send mmol/L.
- **Entry shape:**
  ```json
  {
    "type": "sgv",
    "sgv": 92,
    "date": 1764799358000,
    "dateString": "2026-12-03T23:42:38.000+01:00",
    "direction": "Flat",
    "device": "LinxLogger"
  }
  ```
  `date` = reading epoch millis (session start + time offset), `dateString` = same instant in ISO-8601.
- **Direction values** (exact strings): `None`, `DoubleUp`, `SingleUp`, `FortyFiveUp`, `Flat`, `FortyFiveDown`, `SingleDown`, `DoubleDown`.
  Mapping from `Trend` (`Trend.kt`):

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

  Trend is computed per reading from the 15 min of readings *up to that reading* (so backfilled readings get their own historical trend, not the current one).
- **Duplicates:** Nightscout de-duplicates entries on `date` + `type`, so re-sending a reading (retry, backfill after reconnect) is safe. The natural key on our side is (session start, time offset).
- Readings flagged **severe** by `SensorStatus` (sensor malfunction, session stopped, …) are **not uploaded**.

#### Components
| Component | Responsibility |
|---|---|
| `NightscoutConfig` | `serverUrl` + `apiSecret` (plaintext), persisted in **DataStore**. Exposes a `Flow<NightscoutConfig?>`; `null`/blank ⇒ upload disabled. Normalises the URL (trailing slash, `https://` default). |
| `NightscoutApi` | **Retrofit** interface: `@POST("api/v1/entries") suspend fun postEntries(@Header("API-SECRET") secretSha1: String, @Body entries: List<NightscoutEntry>): Response<Unit>`. Plus `NightscoutEntry` DTO (kotlinx.serialization or Moshi). |
| `NightscoutRepository` | Converts `GlucoseReading` → `NightscoutEntry` (mg/dL, `Trend` → direction, ISO date), SHA-1 hashes the secret (`MessageDigest.getInstance("SHA-1")`, lowercase hex, cached per secret), performs the POST. Implements `GlucoseUploader`. |
| `RetryQueue` | **Room** table `pending_upload` (`sessionStartMillis`, `timeOffsetMin` as composite PK, `mgdl`, `epochMillis`, `direction`, `attempts`, `lastError`, `createdAt`). Every new reading is inserted here first; rows are deleted only after a 2xx response. Survives crash/reboot. |
| `SyncWorker` | **WorkManager** `CoroutineWorker`. Drains `RetryQueue` in batches (oldest first, e.g. 100 per POST). Constraint: `NetworkType.CONNECTED`. On failure returns `Result.retry()` with **exponential backoff** (`BackoffPolicy.EXPONENTIAL`, start 30 s, WorkManager caps at 5 h). Enqueued as unique work (`ExistingWorkPolicy.KEEP`/`APPEND_OR_REPLACE`) whenever new readings are queued. |
| Settings screen | Compose UI: server URL field, API secret field (password-masked), **"Test connection"** button (e.g. `GET /api/v1/status.json` with the same header → shows ✓ / error), Save. Reached from the main screen top bar. |
| `SyncStatusFlow` | `StateFlow<SyncStatus>` with `lastSyncedAt: Long?`, `pendingCount: Int` (Room `Flow<Int>` count of `pending_upload`), `lastError: String?`. Main screen shows e.g. "Nightscout: synced 23:42 · 0 pending" or "3 pending · HTTP 401". |

#### Transport abstraction (backend must be swappable)
Everything above the transport talks only to an interface; Nightscout is one implementation:
```kotlin
interface GlucoseUploader {
    /** Upload a batch. Must be idempotent: re-sending the same reading is allowed. */
    suspend fun upload(readings: List<PendingUpload>): UploadResult
}

sealed interface UploadResult {
    object Success : UploadResult
    data class RetryableError(val message: String) : UploadResult   // network, 5xx, timeout → keep in queue, backoff
    data class PermanentError(val message: String) : UploadResult   // 401/403 bad secret, 400 bad payload → keep in queue, surface in UI, don't hammer
}
```
`SyncWorker` and `RetryQueue` depend only on `GlucoseUploader` (provided via a small factory/DI). Future backends (custom HTTP, MQTT, WebSocket) implement the same interface; no changes to queueing, worker or UI.

#### Rules & gotchas
- **Never log the API secret or its hash.** Log only the HTTP status/error text.
- HTTP status handling: 2xx ⇒ delete rows; 401/403 ⇒ `PermanentError` ("check API secret"), stop retrying until config changes; 4xx other ⇒ `PermanentError`; 5xx / IOException ⇒ `RetryableError`.
- Self-hosted on a LAN over plain `http://` needs a `network_security_config.xml` allowing cleartext for that host only — prefer HTTPS (reverse proxy) and don't enable global cleartext.
- Upload is decoupled from BLE: `BleManager` only inserts into `RetryQueue` and enqueues `SyncWorker`; it never waits for the network.
- New dependencies: Retrofit + OkHttp (+ logging interceptor in debug, with the `API-SECRET` header redacted), kotlinx.serialization or Moshi converter, Room, WorkManager, DataStore.

**Done when:** readings appear in Nightscout within ~1 min of the CGM storing them; turning Wi-Fi/mobile data off queues readings (pending count grows) and they all arrive, without duplicates, once the network is back; a wrong API secret shows a clear error in the UI.

### M10 — Data Integrity & Sync
Sequence numbers, server-side deduplication, sync status UI. Time offset per session is already a monotonic sequence number.

### Mβ — Settings & Observability
Alert thresholds (mmol/L), debug screen, CSV export. Optional mg/dL toggle (default stays mmol/L).

## Current Status
M1–M3 done. M4/M5 verified on device except link loss, Bluetooth toggle and sensor change. M6 done: runs in the background with an ongoing notification, restarts after boot/update. M7 done: allowlisted, survives forced Doze. M8: readings persisted in Room, restart resumes from the DB. 48 unit tests + 4 on-device DAO tests pass. Next: M9 (Nightscout).
