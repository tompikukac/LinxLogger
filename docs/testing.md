# Testing track and test log

Moved from CLAUDE.md on 2026-12-11. Record every test run in the log below. Section names such as "Protocol Reference", "Development workflow" or "Conventions" refer to CLAUDE.md.

## T — Testing Track (independent, run any time)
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

**T2 — Upload & server (after M12a/M12b/M13)**: server down (notebook asleep), server moved to the NAS (no gap, no duplicates), InfluxDB down and catching up, disaster-recovery drill (`setup.sh` + `influx restore`), Wi-Fi off, wrong URL, wrong token, weeks-long backlog (synthetic data), duplicates after re-sync, two users, DST/timezone change, Tailscale off.

**T3 — Data (after M9)**: retention boundaries, DST days, Room migrations (`MigrationTestHelper`), large DB performance.

**T4 — Automated BLE failure tests (after M14)**: with a fake GATT layer — GATT 133, disconnect mid-poll, RACP busy (`0xFE`), RACP timeout, CRC failures, session change, Bluetooth off during setup.

**T5 — Alarms (after M11)**: urgent low with the screen off / in Doze / in Do Not Disturb, snooze and re-alert, signal-loss alarm when walking out of range, no alarm on backfilled or stale data, alarm while the Linx app also alarms (no confusion).

**Scenario runs (after M19):** each M19 scenario on the emulator (`mockDebug`) as a repeatable regression check before device runs — gaps, duplicates, out-of-order, CRC errors, session end, threshold crossings.

**T6 — Watch (after M20):** watch out of Bluetooth range of the phone (stale → no data → recovers), phone app killed, watch reboot, ambient mode, alerts with the screen off.

## M21 — Intensive testing (planned 2026-12-12, user: "create an intensive testing milestone with the currently uncovered tests")
Collects **every test that is still open** across the milestones and T1–T6, as one checklist to work through — nothing here is new functionality. Start only when the user asks; blocks can be run in any order and over several days. Each run goes into the **test log** below (❌ ⇒ fix, then run again).

**Rules for the runs:** tests that disturb the Linx app (Bluetooth off, force-stopping it) need the user's OK first and stay short; never restart the NAS containers except D2; the mock build never points at the NAS; no automated taps on phone or watch (the user does them, Claude reads logs, `dumpsys` and screenshots). Glucose can't be made low/high on purpose — alarms on the real sensor use the **threshold trick** (set Low just above / High just below the current value), urgent low only on emulators.

**Fixed dates:** current sensor ends **2026-12-25 ≈ 19:16** (started 12-10 19:16, 360 h) ⇒ block E; daylight-saving change **2027-03-28** ⇒ D9; first hourly roll-up of 90-day-old data **≈ 2027-03-10** ⇒ G5.

**Suggested order:** G and F (Claude alone, no phone needed) → A (one ~1 h session at the desk, phone + watch) → C → B and D during normal days → E at the sensor end → D9 / G5 in March.

### A — Alarms and watch alerts (M11, M20b-1, T5) — phone + watch, ~1 h
| # | Test | How | Pass |
|---|---|---|---|
| A1 | Real Low alarm on phone + watch | Low on, threshold just above the current value; Watch alerts › Low on | within ~2 readings both alarm; watch "LinxLogger · Low" + alarm time; log "⚠ Alarm: Low … (also on watch)" |
| A2 | Unattended repeat | leave A1 alone 5 min | phone and watch alert again; log "Alarm again" |
| A3 | Snooze on the watch | tap "Snooze N min" on the watch | phone alarm gone too, log "Alarm snoozed"; after the snooze time it returns if still below |
| A4 | Swipe on the phone = snooze | swipe the phone's alarm away | snoozed; watch alert removed |
| A5 | Recovery clears | lower the threshold below the value | "Alarm cleared"; gone on phone and watch |
| A6 | Watch switch off | Watch alerts › Low off, repeat A1 | phone only, nothing on the watch, no "(also on watch)" |
| A7 | Watch out of reach at alarm time | watch Bluetooth off (or far away), repeat A1 | phone alarms, log "(no watch connected)", nothing arrives on the watch later |
| A8 | Disconnect during an alarm | A1 active, then Disconnect in the app | all alarms gone on phone and watch |
| A9 | High alarm | only when glucose > 8.0 (High's lowest threshold), else via F | as A1 |
| A10 | Screen off + Doze | phone unplugged, screen off ≥ 30 min, then A1 by threshold (set before locking) | alarm within one reading of the crossing |
| A11 | Signal loss | Signal loss on (20 min), together with B1 (walk away ≥ 25 min) | alarm after 20 min (in Doze up to ~5 min later); cleared after rejoin; no glucose alarm from the backfilled readings |
| A12 | Urgent low (loud, full screen, DND) | emulators (F): urgent low by "Inject a reading" 2.5 with the screen locked and DND on | insistent sound until touched, full screen over the lock screen, sounds through DND only with "Override Do Not Disturb" on its channel; watch emulator 4 × 1 s vibration |
| A13 | Falling / rising fast | emulators, scenario *Fast rise and fall* | ⇊/⇈ alarms with the trend arrows, once per episode |
| A14 | Linx app alarming at the same time | whenever it happens naturally | the two are easy to tell apart ("LinxLogger" label) — note in the log |

### B — Sensor link on the phone (M4, M5, T1)
| # | Test | How | Pass |
|---|---|---|---|
| B1 | Sensor out of range | walk ≥ 15 m away 10–25 min (with A11) | waiting state, no own reconnect attempts while the link is down; back ⇒ rejoin ~2 s after the Linx app, "Back online after N min — M reading(s) backfilled", no gap |
| B2 | Bluetooth off/on | ⚠ user's OK (also disconnects the Linx app) — 1 min off | "Bluetooth is off" state; on ⇒ recovers by itself, backfill |
| B3 | Real overnight Doze | phone unplugged and still all night | next morning: no gaps in the list/chart, uploads complete |
| B4 | Linx app force-stopped | ⚠ user's OK, max 10 min (its alarms are off meanwhile) | our polling keeps going while the link stays up; if the link drops we wait (no data, intended); Linx app restarted ⇒ everything back |
| B5 | Real signal drop (join-only) | passive — check the log after the next 0x08 drop | the Linx app reconnects first, we join ~2 s later (open ⏳ row below) |
| B6 | Permissions revoked | while running: notifications, then Nearby devices | Settings shows the problem in red; granted again ⇒ recovers without a restart |
| B7 | Phone reboot (full check) | reboot | service up by itself, backfill, upload continues, watch gets the value again |
| B8 | App update while monitoring | `adb install -r` of a new build | restarts by itself (`MY_PACKAGE_REPLACED`) — on 2026-12-12 `pidof` was empty right after the install, so check how long it takes or whether it needs the app opened |

### C — Watch display (M20a, M20d, T6)
| # | Test | How | Pass |
|---|---|---|---|
| C1 | Ambient (always-on) look | lower the wrist until it dims; screenshot | readable, no large bright areas |
| C2 | Disconnect on the phone | Disconnect in the phone app | last value dimmed, "Monitoring stopped on the phone", from 15 min the age tag; Connect ⇒ back within a minute, value drawn again |
| C3 | Real outage | watch out of reach of the phone ≥ 15 min | dimmed at 5 min, "32m old" + "Phone out of reach" within 5 min of 15; back ⇒ value, gauges and 3-h history back |
| C4 | Watch reboot | reboot the watch | face and complications come back with the last value, then update |
| C5 | Phone app killed | `am kill` / force-stop LinxLogger on the phone | watch goes stale, recovers after the watchdog restart |
| C6 | Low values on the graph | when glucose < 4.5 | newest dot inside the round edge (fitted axis, 2026-12-12) |
| C7 | Watch battery | one normal day with the face | battery use noted (compare with the stock face) |
| C8 | Sensor change / warm-up on the watch | with block E | sensible text during "session ended" and warm-up, no stale value shown as current |

### D — Upload and server (M12b steps 9–12, M13, T2)
| # | Test | How | Pass |
|---|---|---|---|
| D1 | Wi-Fi off 10 min (M12b step 9) | phone Wi-Fi off (mobile data via Tailscale counts too once D5 works) | "Server not reachable · N waiting" (grey); back ⇒ caught up, no gap, no duplicates in InfluxDB |
| D2 | NAS reboot (step 10) | user's timing | containers back, Grafana datasource + dashboard still there, waiting readings arrive by themselves |
| D3 | Scheduled backup + restore check (step 11) | DSM Task Scheduler, `backup.sh --bucket linxlogger`; restore into `linxlogger_restore_test` | backup folder per day, pruning to 14; restored `count()` = live count; test bucket removed |
| D4 | Disaster-recovery drill (step 12 a + b) | as in M12b | data count matches; config rebuilt by `setup.sh`; phone uploads again |
| D5 | Mobile data via Tailscale (M13) | away from home, Wi-Fi off | readings in Grafana within ~1 min |
| D6 | Tailscale off/on (M13) | Tailscale off 10 min | readings wait, arrive after it is on again |
| D7 | Long backlog | Tailscale off for ~1 day (or synthetic data on the **local** stack) | one catch-up, all readings, no duplicates, no timeouts |
| D8 | Wrong URL | Test connection with a wrong host | clear error text, nothing lost |
| D9 | Daylight-saving change | 2027-03-28 | app chart/day boundaries and the dashboard correct across the 1-hour jump; averages/TIR not skewed |

### E — Sensor end, pause and new sensor (M17, M4) — 2026-12-25
| # | Test | How | Pass |
|---|---|---|---|
| E1 | Session end | at ≈ 19:16 | "Sensor session ended", no signal-loss alarm, no stale value as current (phone and watch) |
| E2 | Pause after 1 day | set Pause without sensor to 1 day before the end; no new sensor for > 24 h | paused ≈ 12-26 19:16: no notification, no alarms, `dumpsys activity services` / `alarm` / `jobscheduler` clean; Settings and Glucose tab "Paused — no sensor since …" |
| E3 | Resume with the new sensor | Linx app starts the new sensor, then open LinxLogger | picks it up, warm-up message, first reading ≈ start + 1 h, watch follows |
| E4 | Pause setting back | 7 days | summary follows |

### F — Emulator regression (M19 mock, phone + Wear emulator)
| # | Test | How | Pass |
|---|---|---|---|
| F1 | Every scenario at ×60 | each M19 scenario (checklist per scenario in CLAUDE.md › Development workflow) | as listed there |
| F2 | Watch on the emulators | Wear emulator paired, `wear` **mock** flavor, watch face + alerts | value, graph, `--`, test alert and a real alert (with A12/A13) |
| F3 | Pause with the mock | *Session ends / stopped* + Pause after 1 day | as E2 within the mock's time |

### G — Automated (Claude, no phone)
| # | Test | How | Pass |
|---|---|---|---|
| G1 | Room migrations + retention on a device | `connectedRealDebugAndroidTest` on the emulator (`MigrationTest`, `RetentionJobTest`, `ReadingDaoTest`, `UploadSyncTest`) | all green |
| G2 | Missing BLE failure cases (T4) | add to `CgmConnectionTest`: link lost during a running RACP request, RACP that never answers (watchdog), Bluetooth off during setup | pass; no write outside RACP/CCCD |
| G3 | Watch-alert rules | make the M20b-1 send/clear decisions in `GlucoseAlarms` pure and unit-tested (send only if `sendsToWatch`, repeats sent, clear only what was sent, snooze clears, stop clears all) | pass |
| G4 | Large database | 1 year of synthetic readings in the mock build | app start, chart 14 d and Stats tabs each < 1 s; DB size as estimated |
| G5 | First real roll-up | ≈ 2027-03-10 on the phone | hourly rows appear, TIR for those days unchanged |

## Test log
| Date | Test | Result |
|---|---|---|
| 2026-12-04 | Forced deep Doze, 6 min | ✅ 6/6 readings |
| 2026-12-04 | App killed (repeatedly) | ✅ watchdog restarted in 0.3 s |
| 2026-12-04 | Force-stop (instrumented test run) | ✅ watchdog restart after 7½ min, 8 readings backfilled |
| 2026-12-04 | Real signal drop (reason 0x08), old autoConnect | ❌ our app re-made the link first, Linx app "signal lost" 16 min ⇒ fixed: join-only |
| 2026-12-04 | Join-only: app start while the Linx app is connected | ✅ joined the existing link in 30 ms, 4 readings backfilled |
| 2026-12-05 | Phone reboot | ✅ app started by itself after boot (`BootReceiver`) |
| 2026-12-07 | InfluxDB down 10 min (T2) | ✅ "not reachable · N waiting", caught up 3 min after restart, 13/13 readings, no gap, no duplicates |
| 2026-12-17 | Watch face old/missing value (S1–S6), simulated with FaceStateTestReceiver | ✅ late, sensor lost 32 min, session ended, warm-up each drawn as sketched and fully back with the next real reading. Found: the Galaxy runtime stops drawing a slot that leaves its "no data" Condition branch (value blank until the face is reinstalled) ⇒ gauges keep their last value, status is a picture |
| 2026-12-17 | Watch face colour band change (evening: value blank at a fresh 9.2) | ❌ branch change green → yellow froze the value ⇒ face rebuilt without `<Condition>` (alpha expressions); ✅ fake 5.6 → 9.2 → 6.5 → old → 7.2 and change −1.2 / +0.6 / +0.1 all drawn |
| 2026-12-17 | BG check note from the phone → Grafana on the NAS (`update.sh`) | ✅ uploaded 22:42, category shown in the strip (user) |
| 2026-12-17 | Grafana strip with the category in front (local stack) | ✅ "Meal · Breakfast…", "Alcohol · Pizza…"; uncategorised notes unchanged, BG check not doubled |
| 2026-12-17 | Note categories + BG check meter value (emulator mock, local Grafana, phone install) | ✅ chips as sketch Cat1, "9,4" accepted, note with only a value saves; list "BG check · 9.4 mmol/L", drop icon on the chart marker, bubble "BG check 9.4 mmol/L"; MigrationTest 11/11 (v6→v7, v1→v7); Grafana table Sensor/Meter/Category/Note; real build on the phone: v6→v7 update, readings continue |
| 2026-12-17 | Notes move on the phone → Grafana (NAS) | ✅ uploaded 22:20:16 (note + tombstone at the old time), Grafana shows it only at the new time (user) |
| 2026-12-17 | Notes edit + delete on the phone → Grafana (NAS) | ✅ 3 note changes uploaded 22:14–22:15, Grafana shows the new text and no deleted note (user) |
| 2026-12-17 | Grafana notes on the NAS (`update.sh`), real note from the phone | ✅ shown in Grafana (user) |
| 2026-12-17 | Grafana notes strip on the local stack (3 d, 7 d) | ✅ only notes in the range, boxes end after 3 h, text inside the boxes, strip and graph time axes within ~2 px. Found: a null row in Flux `union` crashes InfluxDB 2.8 (500) ⇒ empty-text rows drawn transparent |
| 2026-12-17 | Grafana notes on the local stack (fake notes, 7 days) | ✅ marks on the glucose graph, Notes table with the value of the same minute, line break as " / ", deleted note hidden, moved note only at its new time |
| 2026-12-17 | Notes on the phone (real): DB v5→v6 update, note added by the user | ✅ readings kept, live readings + upload continued; "Uploaded 1 note change(s)" 21:48:08 and 21:48:43 (InfluxDB accepted). Grafana display not built yet |
| 2026-12-17 | Notes on the emulator (mock): chart tap → + → note → marker → bubble; Notes tab New note, edit, delete + Undo; MigrationTest v5→v6, v1→v6 | ✅ all as sketched; FAB moved into the Scaffold so the Undo bar lifts it |
| 2026-12-07 | Wrong write token (Test connection) | ✅ red "Token not accepted — check the write token" |
| 2026-12-10 | Sensor end (15 days) + sensor change | ✅ `SessionEnded` at 18:07; new sensor detected and joined automatically 19:16. ❌ crash loop on the new sensor's all-zero session start (twice, until the Linx app started the session) ⇒ fixed: `SensorNotStarted` state + warm-up text, verified on the phone during warm-up |
| 2026-12-10 | New sensor: no readings 45 min after the warm-up | ❌ the sensor answers RACP "≥ 0" with "no records" although it held 104 records (diagnostic `04 01` / `01 01`) ⇒ fixed: never ask below offset 1; all readings from minute 60 on stored, live polling normal; values match the Linx app (user, 2026-12-10) |
| 2026-12-12 | M20b-1 test alert via Galaxy Wearable forwarding | ❌ never reached the watch: Galaxy Wearable classifies LinxLogger `option:IGNORE` (watch app with the same package installed) ⇒ rebuilt: alerts go to the watch app over the Data Layer |
| 2026-12-12 | M20b-1 "Send test alert to watch" (Data Layer, watch app v2) | ✅ arrived on the Galaxy Watch 4 |
| 2026-12-21 | Linx app force-stopped 4½ min while we were connected (tick-silence fix) | ❌ F003 ticks kept coming every minute, our client kept the link, the Linx app couldn't reconnect; after stopping our app it reconnected within ~15 s ⇒ replaced by the 10-min presence check |
| 2026-12-21 | 10-min presence check, Linx app connected (17:50) | ✅ closed 2 s, link still up ⇒ quiet rejoin in ~4 s, UI stayed Ready, readings continued |
| 2026-12-21 | 10-min presence check, Linx app force-stopped (18:46) | ✅ next check 18:55:50: link not listed ⇒ released, no GATT client left; Linx app restarted 18:56:08, reconnected, we joined (Ready 18:56:41), both connected, readings continued |
| 2026-12-21 | Link-up broadcast (`ACL_CONNECTED`) at the Linx app's reconnect | ❌ never delivered to our receiver (NOT_EXPORTED); joined 25 s later via the fallback ⇒ receiver now EXPORTED |
| 2026-12-21 | Re-test with the EXPORTED receiver (Linx app force-stopped 19:08) | ✅ released 19:11:51, Linx app restarted 19:11:58 and reconnected 19:12:03, broadcast arrived 0.14 s later, joined 2 s after it, Ready 19:12:05.9 |
| — | Join-only: next real signal drop | ⏳ expect: Linx app reconnects first, we join ~2 s later |

