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
| 2026-12-07 | Wrong write token (Test connection) | ✅ red "Token not accepted — check the write token" |
| 2026-12-10 | Sensor end (15 days) + sensor change | ✅ `SessionEnded` at 18:07; new sensor detected and joined automatically 19:16. ❌ crash loop on the new sensor's all-zero session start (twice, until the Linx app started the session) ⇒ fixed: `SensorNotStarted` state + warm-up text, verified on the phone during warm-up |
| 2026-12-10 | New sensor: no readings 45 min after the warm-up | ❌ the sensor answers RACP "≥ 0" with "no records" although it held 104 records (diagnostic `04 01` / `01 01`) ⇒ fixed: never ask below offset 1; all readings from minute 60 on stored, live polling normal; values match the Linx app (user, 2026-12-10) |
| 2026-12-12 | M20b-1 test alert via Galaxy Wearable forwarding | ❌ never reached the watch: Galaxy Wearable classifies LinxLogger `option:IGNORE` (watch app with the same package installed) ⇒ rebuilt: alerts go to the watch app over the Data Layer |
| 2026-12-12 | M20b-1 "Send test alert to watch" (Data Layer, watch app v2) | ✅ arrived on the Galaxy Watch 4 |
| — | Join-only: next real signal drop | ⏳ expect: Linx app reconnects first, we join ~2 s later |

