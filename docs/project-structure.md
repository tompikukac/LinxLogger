# Project structure (annotated)

Moved from CLAUDE.md on 2026-12-11. Keep it current when files are added or change role. Section names such as "Protocol Reference", "Development workflow" or "Conventions" refer to CLAUDE.md.

```
LinxLogger/
├── README.md                      # user-facing feature list — keep current
├── server/influx/                 # M12a: InfluxDB + Grafana — compose (local test), setup.sh, smoke-test.sh, backup.sh, Grafana provisioning + dashboard (see "Server Project")
├── local.properties.example       # committed template
├── local.properties               # git-ignored, contains real MAC
├── build.gradle.kts               # root, plugin declarations only
├── wear/                          # M20a: watch app — complication data sources (GlucoseComplication.kt: glucose text/gauge, change, TIR, average, age; SparklineComplication small 3-h picture; GraphComplication M20d wide 3-h graph) + StatusComplication (picture over the value: veil, age tag, reason — rules in pure FaceStatus) + Data Layer listener (GlucoseListener; M20b-1 also /alert messages ⇒ AlertNotifier own notifications + vibration, AlertActionReceiver Snooze ⇒ phone, MainActivity = the one screen to allow notifications), History/Sparkline (pure); no screen; `src/debug/` FaceStateTestReceiver (adb: fake an old/missing-value state)
├── watchface/                     # M20d: watch face, Watch Face Format v1 (no code): make_watchface.py generates src/main/res/raw/watchface.xml (design H) and draws res/drawable-nodpi/pointer.png + shoe.png; res/xml/watch_face_info.xml, preview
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
│       │       │   ├── SensorPhase.kt     # pure: new sensor warming up (started, no reading yet) + texts; not-started is BleState.SensorNotStarted (2026-12-10)
│       │       │   ├── Platform.kt        # interfaces: Scheduler, WakeLock, BluetoothEnvironment, GattClient, GattEvents (fakes in CgmConnectionTest)
│       │       │   ├── android/           # AndroidScheduler (main Handler), AndroidWakeLock, AndroidBluetooth (env + GattClient: op queue, callbacks hopped to main; F003 wake lock taken on the binder thread)
│       │       │   ├── GattOpQueue.kt     # one outstanding GATT op at a time (generic, tested)
│       │       │   ├── Racp.kt            # pure: RACP request bytes, response code, log text (tested)
│       │       │   ├── BleModels.kt       # BleState (incl. SensorNotStarted), GlucoseReading, SessionInfo
│       │       │   ├── EventLog.kt        # on-screen event log (last 300) + logcat
│       │       │   ├── CgmParser.kt       # pure Kotlin: 2AA7/2AAA/2AA9/2AAB parsing, SFLOAT, CRC, status bits, gaps
│       │       │   ├── Reliability.kt     # pure: ReconnectBackoff, LinkDiagnosis (temporary loss vs session over)
│       │       │   ├── Backfill.kt        # pure: RACP start offset (resume / initial 3 h / 24 h cap)
│       │       │   └── Trend.kt           # trend arrow from recent readings
│       │       ├── data/
│       │       │   ├── AppDatabase.kt     # Room DB v7 (singleton, MIGRATION_1_2 … _6_7; v6 = notes table, v7 = notes.bgMgdl), schemas exported to app/schemas/
│       │       │   ├── NoteEntity.kt      # notes table (id, time, text, category key, bgMgdl (meter value of a BG check, v7), created/updated, deleted, uploadedAt, serverEpochMillis)
│       │       │   ├── NoteDao.kt         # observe, pending upload, markUploaded/removeDeleted guarded by the version (updatedAtMillis)
│       │       │   ├── ReadingEntity.kt   # readings table, PK (session start, time offset)
│       │       │   ├── ReadingDao.kt      # insert-ignore, observe session, max offset
│       │       │   ├── Retention.kt       # pure: 90 d raw → hourly forever (no daily since v5), aggregation + `TirCounts` (M9, revised 2026-12-06)
│       │       │   ├── AggregateEntities.kt # readings_hourly (+ sumSqMgdl since v4, 5 TIR band counts since v5)
│       │       │   ├── RetentionDao.kt    # per-hour roll-up transactions, tier counts, moments
│       │       │   ├── RetentionJob.kt    # applies the rules hour by hour (idempotent)
│       │       │   └── RetentionWorker.kt # WorkManager: daily + on process start
│       │       ├── device/
│       │       │   ├── DeviceSource.kt    # M19: interface for the sensor list (DeviceScanner real, MockDevices mock)
│       │       │   ├── DeviceScanner.kt   # bonded + connected + scan → candidates
│       │       │   ├── DeviceSelection.kt # pure auto-selection logic (unit-tested)
│       │   ├── IdlePolicy.kt      # M17 pure: last seen, when to pause (N days without a sensor), which sensor resumes
│       │       │   └── DeviceStore.kt     # DataStore: chosen sensor, session end, monitoring flag, M17 pausedSince + pauseAfterDays
│       │       ├── upload/            # M10b engine + M12a InfluxDB: GlucoseUploader + Uploaders, InfluxUploader (OkHttp, 413 split, empty-write test),
│       │       │                      #        InfluxLine (pure: line protocol, URL, results), UploadConfig/Settings, UploadStore (token in DataStore),
│       │       │                      #        UploadHttp (pure), UploadBatch (pure), SyncWorker, SyncStatus(Text), UploadRepository,
│       │       │                      #        NoteSync (pure-ish: note points + tombstones, batches, after the readings)
│       │       ├── data/meals/        # M22: meals.db (Room v1, kept beyond 90 days) — MealResponseEntity/Dao, MealResponseJob (evaluates meal notes, run by RetentionWorker and the Stats pages)
│       │       ├── notes/             # NotesRepository (add/edit/delete/undo, glucose at a time ±5 min), NoteRow (list row), NoteCategory (6 categories, keys, meter value parsing), FoodParser (M22: food + amount + unit from a meal note's first line, live preview)
│       │       ├── alarm/             # M11: AlarmEvaluator (pure) + AlarmText, AlarmSettingsStore, AlarmNotifier (channels),
│       │       │                      #      GlucoseAlarms (runner), AlarmActionReceiver (snooze), AlarmActivity (full screen)
│       │       │                      #      M20b-1: WatchAlert + WatchAlertOut (alarms to the watch; implemented by watch/WatchSync, which sends /alert, /alert/clear;
│       │       │                      #      watch/WatchActionListener receives the watch's /alert/snooze)
│       │       ├── stats/
│       │       │   ├── DailyTir.kt        # pure: TIR per period (7/14/30/90 calendar days incl. today) + per local day, five `TirRange`s on the displayed value (the dashboard's bands incl. mid-high, 2026-12-07; `RangeCounts`), coverage, severe excluded (`TirPeriod`, `DayTir`, `target` = 3.9–10.0, `above` = > 10.0)
│       │       │   ├── Summary.kt         # M22 pure: summary numbers for a period vs the one before (bands, episodes ≥ 15 min, hourly medians, night/day, meals/exercise/alcohol/BG checks from notes)
│       │       │   ├── SummaryText.kt     # M22 pure: Hungarian findings (top 5 insights, few-readings warning) + the Hungarian "Elemzés Claude-dal" text (SummaryTest)
│       │       │   ├── SummaryInsights.kt # M22 pure: relationships — lows' preceding events, rebound, evening events vs night, foods, dawn rise, weekend, halves, unnoted rises
│       │       │   ├── MealResponse.kt    # M22 pure: one meal's response (start, peak, back ≤ 10, load, 5-min curve, exclusion reason) (MealResponseTest)
│       │       │   ├── FoodStats.kt       # M22 pure: food list — medians per food + amount, rise per unit, combos, left-out counts (FoodStatsTest)
│       │       │   ├── TimeInRange.kt     # pure: 24 h low / mid / mid-high / high shares + bar layout
│       │       │   ├── Variability.kt     # pure: Moments (n, Σ, Σ²), SD/CV/GMI per period (7/14/30/90 d, ≥ 70 %), this vs previous 7 days, daily + rolling-7 CV trend (DST days), CvBand traffic light
│       │       │   ├── Agp.kt             # pure: 96 local 15-min slots, 5/25/50/75/95th percentiles (≥ 5 readings, circular ±30 min smoothing), TirBand (5 consensus bands on the displayed value), covered days, mean/CV/GMI
│       │       │   ├── SensorTimeLeft.kt  # pure: one-line time left on the glucose card (≥ 24 h "N days left" rounded UP like the Linx app — 3 d 21 h = 4 days, < 24 h "N hrs left" / < 1 h "N min left" = urgent → bold, "Sensor ended"); from `SessionInfo.endsAtMillis`, 30 s ticker in `GlucoseCard`
│       │       │   ├── GlucoseDelta.kt    # pure: 15-min change = displayed latest − displayed reading closest to 15 min earlier (13–17 min), null if missing/severe; DeltaBand (user spec: stable ±0.5, changing ≤ +1.5 / ≥ −1.0, fast ≤ +2.5 / ≥ −1.5, very fast beyond; boundary → calmer band, compared in tenths)
│       │       │   ├── GlucoseForecast.kt # pure: 30-min forecast (design B) — least-squares parabola over the last 20 min; slowing ⇒ runs to its turning point (expected peak/low) and stays flat, else the current slope as a straight line; band = fit RMS (≥ 0.1) + 0.03/min; null without ≥ 12 readings, gap ≤ 5 min, latest ≤ 5 min old, no fault, RMS ≤ 0.35; clamped 2.2–22.2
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
│       │           ├── MainScreen.kt    # shell: bottom navigation Glucose (default) — in landscape a side rail instead of title bar + bottom tabs (design A, 2026-12-24), full-screen chart switch (design C) · Notes (2026-12-17; note window + Undo snackbar + New note button) · Stats; Settings = gear at the top right ⇒ own page with back arrow (2026-12-17, user; before: 3 tabs since 2026-12-06: AGP/Variability/GMI as Stats sub-tabs, Sensor merged into Settings; tab state declared before the overlays so it survives them), picker + event-log overlays, Back → Glucose
│       │           ├── ScreenState.kt   # one immutable state per tab (item 17): GlucoseUiState, StatsUiState, SettingsUiState — built in MainViewModel (`glucoseUi`/`statsUi`/`settingsUi`, `combine` + `WhileSubscribed`)
│       │           ├── Previews.kt      # Android Studio @Previews with synthetic data (never real readings/MAC): glucose card, averages + TIR, Glucose tab, Stats › TIR, Settings, explanation card; large-font (1.5×) variants
│       │           ├── VariabilityScreen.kt # Stats sub-page (2026-12-06, from the Grafana-style sketch): period 7/14/30/90 d, big CV + traffic-light strip, SD, mean + GMI (≥ 14 d), this vs previous 7 days, CV trend 30/60/90 d (daily dots + rolling 7-day line), explanation
│       │           ├── GmiScreen.kt     # Stats sub-page (2026-12-06, from the GMI dashboard sketch): period 14/30/90 d, big GMI + mmol/mol + traffic-light strip (< 7 / 7–8 / > 8 %), disclaimer, data sufficiency ring (covered days of 90), GMI per period, 90-day average trend (daily dots + 14-day line, GMI 7/8 % lines), monthly GMI bars (12 months, ≥ 14 covered days, running month faded), GMI → mmol/mol table
│       │           ├── AgpScreen.kt     # Stats sub-page (2026-12-06, from the AGP dashboard sketch): period 14/30/90 d, summary (covered days, average, GMI, CV), AGP chart (median, 25–75 / 5–95 % bands, 0 to a dynamic top = highest 95th percentile + 0.5 rounded up to even, 12–22 mmol/L (`Agp.chartTop`, 2026-12-10), 3.0/3.9/10.0 lines, night 23–06 + meal zones 7–9/12–14/18–20), five consensus TIR bands donut + table with goals, note
│       │           ├── TirScreen.kt     # Stats sub-page TIR (M15 item 16, 2026-12-06): period 7/14/30/90 d (calendar days incl. today), big % in range + coverage / collecting text, stacked bar, five dashboard bands (`TirRange`, card range colours via `rangeColor`) with time/day + goals, rows "above 10.0" < 25 % / "in 3.9–10.0" > 70 %, per-day stacked bars (% in 3.9–10.0 on top for ≤ 14 d, today and days < 70 % faded, baseline), note
│       │           ├── StatsScreen.kt   # Stats tab (layout A, 2026-12-06): TabRow AGP · TIR · Variability · GMI (AGP first, default page) + HorizontalPager (swipe); page kept in MainScreen, title bar shows the page name
│       │           ├── SummaryScreen.kt # M22 Stats › Összegzés (first page, Hungarian): period 7/14/30/90, relationships, numbers vs the period before with goals, "Elemzés Claude-dal" (SummaryShareIntent: Claude app, else chooser)
│       │           ├── FoodsScreen.kt   # M22 Stats › Ételek (Hungarian): one card per food with amounts side by side, combinations, left-out counts
│       │           ├── ExplainCard.kt   # foldable explanation at the bottom of each Stats page (item 10): headline always shown, details behind "What does this mean?" (GMI disclaimer with ⚠)
│       │           ├── StatsCommon.kt   # shared stats helpers (item 17): tirColor, goal, cvColor, gmiColor, collectingText, TrafficStrip, one()/mmolText()
│       │           ├── SegmentedChoice.kt # small segmented buttons (chart range, periods); narrow form (chart range buttons): each choice only as wide as its text, no 48 dp minimum, taller instead
│       │           ├── TimeInRangeCard.kt # 24 h time in range: vertical 92 dp bar, 4 bands (low/mid/mid-high/high), ranges left, % right aligned to the segments, bracket = 3.9–10.0 (2026-12-06)
│       │           ├── AveragesCard.kt  # 24 h + overnight (03–07) averages on a 3–10 scale (numbered 3 … 10 with notches since item 11), typical range shaded (layout D, 2026-12-05); 24 h bar with a mauve ±SD bracket + chip row "SD 1.1 steady" / "CV 17 % stable" and the ±SD range (option B2, 2026-12-07; `AverageStat.sdMmol`/`cv`, `sdBand`)
│       │           ├── GlucoseScreen.kt # tab 1, one scrolling page (plan C, 2026-12-06): glucose card, connection hint, **readings card right under the value** (range buttons + list toggle + chart/list in one card; heading only in list mode since the 7 d / 14 d buttons, 2026-12-06), averages, time in range; chart fixed 170 dp ⇄ short list (last 60 readings, non-lazy) + "Show all" → full lazy list screen (Back returns), server line at the end
│       │           ├── GlucoseCard.kt   # current-value card (value, arrow, age, warnings, 15-min change, time left) — split from GlucoseScreen (item 17); `compact` slim form for the landscape Glucose page and the full-screen chart (2026-12-24)
│       │           ├── ReadingsList.kt  # short list (last 60) + full lazy list with "N min missing" gap rows — split from GlucoseScreen (item 17)
│       │           ├── ChangeIndicator.kt # 15-min change on the glucose card (plan B4, 2026-12-06): signed number in the card's text colour + "mmol/L", square vertical gradient bar (design G1: mint → brick red blended in Oklab, 1 dp white border, black level line, no pointer; stretched-middle scale `ChangeBarScale`); colours `Change*`
│       │           ├── TrendArrow.kt    # trend arrow drawn as a vector (→ ↗ ↑ ⇈ …), next to the value on the glucose card
│       │           ├── ChartViewport.kt # pure: visible window (live = ends now), presets 2/8/24 h/7 d/14 d (`presetLabel`), pinch/drag transform clamped to 1 h – 14 d inside the last 14 days, tick step (… 3 h, 6 h up to 3 days, then whole days), `isMultiDay`
│       │           ├── NotesScreen.kt   # Notes tab: notes by day, value at that time, "waiting to upload", empty state; NewNoteButton
│       │           ├── NoteSheet.kt     # note window (bottom sheet): time (date → time pickers), value pill, category chips (Cat1) + meter field for BG check, text, Delete/Cancel/Save; NoteDraft, noteSummary, noteTimeLabel/noteDayLabel
│       │           ├── NoteIcons.kt     # category icons as ImageVectors (drop, fork + knife, runner, glass, sensor disc, dots; plain page = no category)
│       │           ├── GlucoseChart.kt  # Canvas line chart, **notes** (2026-12-17): "+" next to the tap popup ⇒ new note at that reading, markers in their own row under the plot (`NOTE_ROW_DP`, only once there are notes; at the top until 2026-12-24) + dashed line up (grouped < 18 dp, count), tap ⇒ note bubble above the marker, tap a note ⇒ edit; viewport from ChartViewport (range buttons + pinch/drag/double-tap; vertical drags left to the page scroll), line coloured by range, target band 3.9–10.0, breaks at gaps; `older` = 14 days of stored readings (`SensorController.chartHistory`, all sensors, refreshed every 10 min while on screen) before the session's last 24 h; **tap = value popup** (2026-12-10, verified on the phone: `detectTapGestures.onTap` — separate from drag/pinch, which cancel the tap — picks the reading closest in time via `ChartMath.nearest`, tolerance ~24 dp / ≥ 90 s, none in a gap; popup in the range colour with value + time (date if not today), marker + dashed line, follows the point while dragging/zooming; tap it again, into a gap or double-tap hides it); > 1 day: thinner line, averaged per 2/5 min (`ChartMath.downsample`, gap limit widened by 2 buckets), day labels (weekday ≤ 8 days, else date) mid-day; y range over max(24 h, window); **day tags** (≤ 1 day, 2026-12-07, sketch B): "‹ MM.dd EEE" at the plot's left edge (date only when a midnight is in view, hidden if it would run into the first midnight tag), dashed mauve line + "MM.dd EEE ›" at each local midnight (`ChartMath.midnights`, DST-safe; tag dropped near the right edge; verified on the phone 2026-12-07)
│       │           ├── FullScreenChart.kt # chart on the whole screen (design C): system bars hidden, range buttons floating over the chart's top left, share + exit top right; opened from the chart card's rightmost button
│       │           ├── ChartArchive.kt    # chart beyond the 14 days in memory (2026-12-30, pure, ChartArchiveTest): what to load for a settled window (± one width, never into the 14 days, reload only when not covered finely enough), buckets per span; loaded by SensorController.chartArchive (raw averaged per bucket in SQL `rawBuckets` + hourly rows > 90 d), held by MainViewModel.showChartWindow
│       │           ├── ChartShare.kt      # share a picture of the chart as shown (2026-12-24), with a two-line caption band (`caption()`, pure, ChartShareTest): PNG to cache/shared/, FileProvider `${applicationId}.fileprovider` (res/xml/file_paths.xml: cache/shared/ only), ACTION_SEND chooser with a read grant
│       │           ├── ChartMath.kt     # pure: y range (≥ 3–12), y ticks, gap segments, range runs (split at boundaries), local-hour time ticks + midnights (DST-safe), downsample per bucket (gaps kept)
│       │           ├── GlucoseRange.kt  # pure: 6 bands for the measurement colour (on the displayed value)
│       │           ├── SensorScreen.kt  # SensorSection (top of Settings: status card with traffic-light dot CvGood/CvBorderline/CvHigh — Ready / on the way / stopped, sensor day, Connect/Disconnect, Event log row "Last reading HH:mm") + EventLogScreen (full screen, back arrow / BackHandler, "Refresh now" in the top bar while Ready, measurement colour)
│       │           ├── EventLogScreen.kt # full-screen event log (back arrow, measurement colour, "Refresh now") — split from SensorScreen (item 17)
│       │           ├── SettingsScreen.kt # Settings page from the top-bar gear (option B, 2026-12-06; no tab since 2026-12-17): sensor section (slot) + menu Alarms · Watch alerts (M20b-1) · Server upload · Background running · Pause without sensor (M17) · Storage, each its own tappable card (one-line summaries, problems in red) → `SettingsSubPage` (full screen, back arrow + BackHandler, measurement colour; page state `settingsPage` in MainScreen) with AlarmCard / UploadCard / PowerCard / StorageCard; build line at the bottom (version · `BuildConfig.GIT_COMMIT`, "+" = uncommitted app/ changes · install time)
│       │           ├── SettingsSummary.kt # pure: menu summaries (alarms "Urgent low < 3.0 · High > 13.0" / "All off", storage "3 745 readings")
│       │           ├── AlarmCard.kt     # alarm switches, threshold/snooze steppers, test, sound settings, permission warnings
│       │           ├── WatchAlertsCard.kt # M20b-1 Settings › Watch alerts: per alarm "also on the watch" (AlarmRule.toWatch), phone rule read-only, watch connected line, test alert
│       │           ├── DevicePicker.kt  # sensor picker screen (full-screen overlay)
│       │           └── PowerCard.kt     # rememberPowerStatus() + background-running card (red badge on the Settings gear when not OK)
│       └── test/java/com/example/linxlogger/
│           ├── CgmParserTest.kt       # parser + trend tests with real captured bytes
│           ├── DeviceSelectionTest.kt # auto-selection rules
│           ├── IdlePolicyTest.kt  # M17 pause threshold, states that never pause, resume with a new / still-running sensor
│           ├── ReliabilityTest.kt     # backoff + loss classification
│           ├── CgmConnectionTest.kt   # M14/T4 with fakes: join-only (no client while the link is down, join 2 s after link-up, other devices ignored), setup → Ready, backfill/resume offsets, only RACP written (never 0x2AAC), record clock, empty/busy retries, F003 tick gap, 10-min presence check (quiet rejoin / release / not during an RACP round), CRC drop + re-request of a broken record inside an answer, link loss, 133, stale callbacks, session end/stopped, Bluetooth off/on, user disconnect
│           ├── RacpTest.kt / GattOpQueueTest.kt # RACP encoding; op queue order, skip, wait, clear
│           ├── SettingsSummaryTest.kt # Settings menu summaries
│           ├── ChartMathTest.kt       # chart axes, gaps, range runs, DST ticks, midnights (DST days), downsampling
│           ├── ChartViewportTest.kt   # presets + labels, forecast strip (span/5, ≤ 30 min), live zoom, clamping to 1 h – 14 d, pan, focus zoom, tick steps
│           ├── GlucoseRangeTest.kt    # range boundaries on the displayed value
│           ├── NotificationContentTest.kt # notification text
│           ├── PowerAdviceTest.kt     # vendor detection + battery steps
│           ├── PersistenceTest.kt     # backfill offsets + entity mapping
│           ├── RetentionTest.kt       # 90-day boundary, weighting, severe exclusion, sensor label
│           ├── AveragesTest.kt        # averages, coverage, severe exclusion, night window incl. DST
│           ├── SensorTimeLeftTest.kt # wording per range, urgency, ended, unknown end
│           ├── GlucoseDeltaTest.kt # change bands + float noise, displayed-value difference, 13–17 min window, severe, signed text
│           ├── GlucoseForecastTest.kt # exact parabola fit, straight-line rise, levelling off at a peak / low, speeding-up fall keeps today's slope, a bend not yet slowing, 2.2 floor, believability limits
│           ├── DailyTirTest.kt        # band counts on the displayed value, per-day bars + totals + coverage, severe excluded, aggregate TIR counts merge (unknown stays unknown)
│           ├── AgpTest.kt             # percentiles, consensus bands, local slots, flat/spread profiles, severe + thin slots, period window
│           ├── VariabilityTest.kt     # moments/merge, CV + GMI traffic lights on the displayed value, period coverage + GMI, week comparison, daily/rolling trend + 14-day mean, monthly GMI, DST day, retention Σ²
│           ├── AlarmEvaluatorTest.kt  # alarm thresholds, in-a-row rule, hysteresis, snooze/re-alert, stale/severe, backfill, signal loss, texts
│           └── UploadTest.kt          # URL/org/bucket/token/name rules, token never printed, line protocol + escaping, write results, 413 split (fake OkHttp), batches + trend, status text, upload guard
│       ├── real/java/…/flavor/Flavor.kt   # M19: real build — Android Bluetooth, DeviceScanner, BT permissions, connectedDevice FGS
│       ├── debug/                         # debug builds only: DiagnoseReceiver (adb-triggered RACP count / report all, see Development workflow)
│       ├── mock/                          # M19: mock build only — AndroidManifest (no BT permissions, specialUse FGS), app name "LinxLogger Mock"
│       │   └── java/…/                    #   flavor/Flavor.kt + MockDataPage.kt (Settings › Mock data); mock/: Scenario (engine), MockEncoding,
│       │                                  #   MockCgm (simulated sensor), MockBluetooth (BluetoothEnvironment/GattClient), MockDevices, MockRuntime
│       ├── testMock/java/…/mock/          # M19: ScenarioTest, MockPipelineTest (every scenario through the real BLE pipeline, fake clock)
│       └── androidTest/…/             # on device: ReadingDaoTest, MigrationTest (v1→…→v7), RetentionJobTest (100 days synthetic → 90 d raw + 240 hourly with TIR counts), UploadSyncTest (fake server)
```

