package com.example.linxlogger

import android.util.Log
import com.example.linxlogger.ble.BleManager
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.data.AppDatabase
import com.example.linxlogger.data.ReadingEntity
import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.device.DeviceCandidate
import com.example.linxlogger.device.DeviceSource
import com.example.linxlogger.device.DeviceSelection
import com.example.linxlogger.device.DeviceStore
import com.example.linxlogger.device.IdlePolicy
import com.example.linxlogger.device.SelectionReason
import com.example.linxlogger.stats.Averages
import com.example.linxlogger.stats.GlucoseAverages
import com.example.linxlogger.upload.UploadRepository
import kotlinx.coroutines.flow.mapLatest
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Process-wide owner of the sensor connection. Built by [AppContainer] (held by [LinxApp]) so it outlives
 * activities; [GlucoseService] keeps the process alive in the background.
 * Everything runs on the main thread.
 */
/** Stored rows: per-minute readings (≤ 14 days), hourly (≤ 60 days) and daily aggregates. */
data class StorageStats(val raw: Int, val hourly: Int)

@OptIn(ExperimentalCoroutinesApi::class)
class SensorController(
    private val ble: BleManager,
    private val deviceStore: DeviceStore,
    private val scanner: DeviceSource,
    database: AppDatabase,
    private val upload: UploadRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val readingDao = database.readingDao()
    private val retentionDao = database.retentionDao()

    val state: StateFlow<BleState> = ble.state
    val log: StateFlow<List<String>> = ble.log
    val session: StateFlow<SessionInfo?> = ble.session

    /**
     * Session to show: the newest one in the database right away (history is visible
     * before the sensor reconnects, e.g. after a reboot), then whatever the sensor reports.
     */
    private val displayedSession: Flow<Long?> = flow {
        emit(readingDao.latestSessionStart())
        emitAll(session.mapNotNull { it?.start?.epochMillis })
    }.distinctUntilChanged()

    /** Last 24 h of the displayed session, oldest first — read back from Room (survives restarts). */
    val readings: StateFlow<List<GlucoseReading>> = displayedSession
        .flatMapLatest { start ->
            if (start == null) flowOf(emptyList())
            // Re-query every few minutes so the 24 h window slides instead of growing.
            else flow { while (true) { emit(System.currentTimeMillis() - DISPLAY_WINDOW_MS); delay(WINDOW_SLIDE_MS) } }
                .flatMapLatest { since -> readingDao.observeSession(start, since) }
                .map { rows -> rows.map { it.toReading() } }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * 24 h and overnight (03–07) averages for the Glucose tab, from the database (all sessions,
     * so a sensor change doesn't matter). Recomputed with every new reading and every 10 min.
     */
    val averages: StateFlow<GlucoseAverages> = combine(
        readings, flow { while (true) { emit(Unit); delay(WINDOW_SLIDE_MS) } }
    ) { _, _ -> }
        .mapLatest {
            val now = System.currentTimeMillis()
            val (nightStart, nightEnd) = Averages.nightWindow(now, ZoneId.systemDefault())
            try {
                val dayPoints = retentionDao.rawPoints(now - Averages.DAY_MS, now + 1)
                GlucoseAverages(
                    day = Averages.average(dayPoints, Averages.DAY_MS),
                    night = Averages.average(retentionDao.rawPoints(nightStart, nightEnd), nightEnd - nightStart),
                    timeInRange = com.example.linxlogger.stats.TimeInRange.of(dayPoints, Averages.DAY_MS),
                    computed = true,
                )
            } catch (e: Exception) {
                Log.w(TAG, "Averages failed", e)
                GlucoseAverages()
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, GlucoseAverages())

    /**
     * Variability tab: SD, CV, GMI per period, week comparison and the daily CV trend, from raw
     * readings (per hour, in SQL) plus the hourly/daily aggregates with a known Σ². Recomputed on
     * start and every 10 min (CV over days barely moves within minutes).
     */
    val variability: StateFlow<com.example.linxlogger.stats.VariabilityData> =
        flow { while (true) { emit(Unit); delay(WINDOW_SLIDE_MS) } }
            .mapLatest {
                val now = System.currentTimeMillis()
                val zone = ZoneId.systemDefault()
                try {
                    val from = com.example.linxlogger.stats.Variability.loadFrom(now, zone)
                    val rows = retentionDao.rawHourMoments(from, now + 1, com.example.linxlogger.ble.SensorStatus.SEVERE_STATUS_BITS) +
                        retentionDao.hourlyMoments(from, now + 1)
                    val buckets = rows.map {
                        com.example.linxlogger.stats.Bucket(it.startMillis, com.example.linxlogger.stats.Moments(it.n.toLong(), it.sum, it.sumSq))
                    }
                    com.example.linxlogger.stats.Variability.compute(buckets, now, zone)
                } catch (e: Exception) {
                    Log.w(TAG, "Variability failed", e)
                    com.example.linxlogger.stats.VariabilityData(computed = true)
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, com.example.linxlogger.stats.VariabilityData())

    private class RawStats(
        val agp: Map<Int, com.example.linxlogger.stats.AgpResult>,
        val tir: Map<Int, com.example.linxlogger.stats.TirPeriod>,
    )

    /** AGP + TIR tabs: one load of the last 90 days of raw readings; start + every 10 min. */
    private val rawStats: StateFlow<RawStats?> =
        flow { while (true) { emit(Unit); delay(WINDOW_SLIDE_MS) } }
            .mapLatest {
                val now = System.currentTimeMillis()
                val zone = ZoneId.systemDefault()
                try {
                    val agpDays = com.example.linxlogger.stats.Agp.PERIOD_DAYS
                    val tirDays = com.example.linxlogger.stats.DailyTir.PERIOD_DAYS
                    // TIR periods are calendar days incl. today ⇒ up to one extra day back.
                    val longest = maxOf(agpDays.max(), tirDays.max()) + 1
                    val points = retentionDao.rawPoints(now - longest * 24 * 3_600_000L, now + 1)
                    RawStats(
                        agp = agpDays.associateWith { com.example.linxlogger.stats.Agp.compute(points, now, zone, it) },
                        tir = tirDays.associateWith { com.example.linxlogger.stats.DailyTir.compute(points, now, zone, it) },
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "AGP/TIR failed", e)
                    RawStats(emptyMap(), emptyMap())
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, null)

    val agp: StateFlow<Map<Int, com.example.linxlogger.stats.AgpResult>?> =
        rawStats.map { it?.agp }.stateIn(scope, SharingStarted.Eagerly, null)

    /** TIR tab: 7 / 14 / 30 / 90 days, per day. */
    val tir: StateFlow<Map<Int, com.example.linxlogger.stats.TirPeriod>?> =
        rawStats.map { it?.tir }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Glucose chart 7 d / 14 d: every stored reading of the last 14 days (all sensors), (time, mmol/L),
     * oldest first. Loaded while the chart is on screen, refreshed every 10 min — the newest
     * minutes come from [readings].
     */
    val chartHistory: StateFlow<List<Pair<Long, Double>>> =
        flow { while (true) { emit(Unit); delay(WINDOW_SLIDE_MS) } }
            .mapLatest {
                val now = System.currentTimeMillis()
                try {
                    retentionDao.rawPoints(now - CHART_HISTORY_MS, now + 1)
                        .sortedBy { it.epochMillis }
                        .map { it.epochMillis to it.mgdl / com.example.linxlogger.ble.MGDL_PER_MMOL }
                } catch (e: Exception) {
                    Log.w(TAG, "Chart history failed", e)
                    emptyList()
                }
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Oldest stored reading (raw or hourly), for how far back the chart may be moved (2026-12-30); null while
     * unknown or nothing stored. Refreshed with [chartHistory] (every 10 min).
     */
    val oldestReading: StateFlow<Long?> =
        flow { while (true) { emit(Unit); delay(WINDOW_SLIDE_MS) } }
            .mapLatest {
                try {
                    listOfNotNull(retentionDao.oldestRaw(), retentionDao.oldestHourly()).minOrNull()
                } catch (e: Exception) {
                    Log.w(TAG, "Oldest reading failed", e)
                    null
                }
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** M22 summary: raw readings in [from, to) (both periods; raw readings exist for 90 days). */
    suspend fun summaryPoints(from: Long, to: Long): List<com.example.linxlogger.data.RawPoint> = retentionDao.rawPoints(from, to)

    /**
     * Chart readings beyond the 14 days in memory (2026-12-30): raw readings averaged per bucket in SQL, and the
     * hourly rows where the raw ones were rolled up (> 90 days, M9). See [com.example.linxlogger.ui.ChartArchive].
     */
    suspend fun chartArchive(req: com.example.linxlogger.ui.ChartArchive.Request): com.example.linxlogger.ui.ChartArchive {
        val perMmol = com.example.linxlogger.ble.MGDL_PER_MMOL
        val raw = retentionDao.rawBuckets(req.fromMs, req.toMs, req.bucketMs).map {
            com.example.linxlogger.ui.ChartBucket(it.t.toLong(), it.minMgdl / perMmol, it.avgMgdl / perMmol, it.maxMgdl / perMmol, it.n)
        }
        val hourly = retentionDao.hourlyRows(req.fromMs - HOUR_MS, req.toMs).map {
            com.example.linxlogger.ui.ChartBucket(it.hourStartMillis + HOUR_MS / 2, it.minMgdl / perMmol, it.avgMgdl / perMmol, it.maxMgdl / perMmol, it.count)
        }
        val hourlyUntil = hourly.maxOfOrNull { it.t }?.let { it + HOUR_MS / 2 }
        return com.example.linxlogger.ui.ChartArchive(
            req.fromMs, req.toMs, req.bucketMs, (hourly + raw).sortedBy { it.t }, hourlyUntil,
        )
    }

    /** Total readings stored on the phone (all sessions). */
    val storedCount: StateFlow<Int> = readingDao.observeCount().stateIn(scope, SharingStarted.Eagerly, 0)

    /** Rows per retention tier (Settings → Storage). */
    val storage: StateFlow<StorageStats> = combine(
        storedCount, retentionDao.observeHourlyCount()
    ) { raw, hourly -> StorageStats(raw, hourly) }
        .stateIn(scope, SharingStarted.Eagerly, StorageStats(0, 0))

    /** The sensor we're using (persisted). */
    val device: StateFlow<CgmDevice?> = deviceStore.saved.stateIn(scope, SharingStarted.Eagerly, null)

    val candidates: StateFlow<List<DeviceCandidate>> = scanner.candidates
    val scanning: StateFlow<Boolean> = scanner.scanning

    /** M17: monitoring paused since the sensor was last seen at this time (null = not paused). */
    val pausedSince: StateFlow<Long?> = deviceStore.pausedSince.stateIn(scope, SharingStarted.Eagerly, null)

    /** M17: days without a sensor before pausing (Settings › Pause without sensor). */
    val pauseAfterDays: StateFlow<Int> =
        deviceStore.pauseAfterDays.stateIn(scope, SharingStarted.Eagerly, IdlePolicy.DEFAULT_DAYS)

    fun setPauseAfterDays(days: Int) { scope.launch { deviceStore.setPauseAfterDays(days) } }

    /** True once [start] has run in this process (so the service/activity don't double-start). */
    var isStarted = false
        private set

    init {
        // Persist every new record. Duplicates (backfill overlap) are ignored by the primary key.
        ble.recordSink = { session, mac, records ->
            val now = System.currentTimeMillis()
            val rows = records.map { ReadingEntity.from(it, session, mac, now) }
            scope.launch {
                // -1 = already stored (backfill overlap); upload only when something is new.
                if (readingDao.insertAll(rows).any { it != -1L }) upload.onNewReadings()
            }
        }
        // Resume polling after the newest stored record instead of re-downloading, so
        // gaps of any length (up to 24 h) are filled. BleManager waits for this answer.
        ble.storedOffsetLookup = { start, done ->
            scope.launch {
                val offset = try {
                    readingDao.maxOffset(start)
                } catch (e: Exception) {
                    Log.w(TAG, "Stored offset lookup failed", e)
                    null
                }
                done(offset)
            }
        }
        // Persist the session end so a finished sensor is recognised after a restart.
        scope.launch {
            session.mapNotNull { it?.endsAtMillis }.distinctUntilChanged().collect { end ->
                device.value?.let { deviceStore.saveSessionEnd(it.mac, end) }
            }
        }
        // While the sensor is gone (session over or link lost), watch for the Linx app
        // connecting a different LinX sensor — i.e. the user changed sensors — and follow it.
        scope.launch {
            while (true) {
                delay(SENSOR_CHANGE_CHECK_MS)
                val st = state.value
                if (st is BleState.SessionEnded || st is BleState.WaitingForSensor) {
                    checkForSensorChange()
                    checkIdle()
                }
            }
        }
    }

    /** Whether the user wants monitoring on (survives restarts; read by the boot receiver). */
    suspend fun isMonitoringEnabled() = deviceStore.monitoringEnabled()

    /** Boot / watchdog restart: monitoring on and not paused (M17). */
    suspend fun shouldRunInBackground() =
        deviceStore.monitoringEnabled() == true && deviceStore.pausedSince() == null

    suspend fun isPaused() = deviceStore.pausedSince() != null

    /** Start monitoring once per process. Safe to call from the service and the activity. */
    fun ensureStarted() {
        if (isStarted) return
        start()
    }

    /**
     * Pick the sensor automatically when possible and connect, otherwise report that
     * the user has to choose (UI opens the picker on [needsSensorChoice]).
     */
    fun start(onNeedsChoice: () -> Unit = {}) {
        isStarted = true
        scope.launch {
            deviceStore.setMonitoringEnabled(true)
            deviceStore.setPausedSince(null)
            val candidates = scanner.refreshBonded()
            val saved = deviceStore.current()
            val selection = DeviceSelection.choose(saved, candidates, BuildConfig.LINX_DEVICE_MAC)
            if (selection == null) {
                ble.note("No sensor selected — choose one")
                onNeedsChoice()
                return@launch
            }
            // Fill in the name if we only knew the MAC (e.g. saved from the BuildConfig fallback)
            val device = candidates.firstOrNull { it.device.mac.equals(selection.device.mac, true) }
                ?.device ?: selection.device
            ble.note(
                when (selection.reason) {
                    SelectionReason.SENSOR_CHANGED -> "New sensor detected: ${device.label} (was ${saved?.label})"
                    SelectionReason.SAVED -> "Using saved sensor ${device.label}"
                    SelectionReason.ONLY_CONNECTED_CGM -> "Found sensor ${device.label} (connected to Linx app)"
                    SelectionReason.ONLY_BONDED_CGM -> "Found paired sensor ${device.label}"
                    SelectionReason.BUILD_CONFIG_FALLBACK -> "Using MAC from local.properties"
                }
            )
            if (device != saved) deviceStore.save(device)

            // Known-finished sensor (end time persisted earlier): don't connect, wait for a new one.
            val end = deviceStore.sessionEnd()
            if (selection.reason == SelectionReason.SAVED && end != null && System.currentTimeMillis() >= end) {
                ble.showSessionEnded(device.mac, end)
                return@launch
            }
            ble.connect(device.mac)
        }
    }

    /** User pressed Disconnect: stop monitoring until they connect again (also across reboots). */
    fun stop() {
        isStarted = false
        ble.disconnect()
        scope.launch {
            deviceStore.setMonitoringEnabled(false)
            deviceStore.setPausedSince(null)
        }
    }

    /**
     * M17: while paused, resume if the Linx app is connected to a usable sensor (a new one, or the
     * saved one with its session still running). Called when the app is opened and every 30 s
     * while it's on screen. True ⇒ monitoring started again (the caller starts the service).
     */
    suspend fun tryResume(): Boolean {
        if (deviceStore.pausedSince() == null) return false
        val saved = deviceStore.current()
        val candidates = try { scanner.refreshBonded() } catch (e: SecurityException) { return false }
        val device = IdlePolicy.resumeWith(saved, candidates, deviceStore.sessionEnd(), System.currentTimeMillis())
            ?: return false
        ble.note("Sensor ${device.label} is connected to the Linx app — monitoring resumed")
        deviceStore.setPausedSince(null)
        deviceStore.setMonitoringEnabled(true)
        if (device != saved) deviceStore.save(device)
        isStarted = true
        ble.connect(device.mac)
        return true
    }

    /** M17: no sensor for the set number of days ⇒ stop everything until a new one appears. */
    private suspend fun checkIdle() {
        val st = state.value
        val sessionEnd = (st as? BleState.SessionEnded)?.endedAtMillis ?: deviceStore.sessionEnd()
        val lastSeen = IdlePolicy.lastSeen(readingDao.latestEpochMillis(), sessionEnd)
        val days = deviceStore.pauseAfterDays()
        if (!IdlePolicy.shouldPause(st, lastSeen, System.currentTimeMillis(), days)) return
        ble.note("No sensor for $days days — monitoring paused; it resumes when you open the app with a new sensor")
        isStarted = false
        ble.disconnect()
        deviceStore.setPausedSince(lastSeen)   // GlucoseService sees this and stops itself
    }

    fun refreshNow() = ble.refreshNow()
    /** Debug: count + report all records (see `CgmPoller.diagnose`). */
    fun diagnose(from: Int? = null) = ble.diagnose(from)

    /** Doze-safe watchdog alarm fired (see WatchdogAlarm). */
    fun onWatchdog() = ble.onWatchdog()

    fun startScan() = scanner.startScan()
    fun stopScan() = scanner.stopScan()

    /** Returns false if it's the sensor we're already actively using (nothing to do). */
    fun selectDevice(device: CgmDevice): Boolean {
        val sameDevice = device.mac.equals(this.device.value?.mac, ignoreCase = true)
        val active = state.value.let {
            it is BleState.Ready || it is BleState.Connecting || it is BleState.DiscoveringServices ||
                it is BleState.Connected || it is BleState.WaitingForSensor || it is BleState.BluetoothOff
        }
        if (sameDevice && active) return false
        isStarted = true
        scope.launch {
            deviceStore.setMonitoringEnabled(true)
            deviceStore.setPausedSince(null)
            deviceStore.save(device)
            ble.note("Selected sensor ${device.label}")
            ble.connect(device.mac)
        }
        return true
    }

    fun reportError(message: String) = ble.reportError(message)
    fun note(message: String) = ble.note(message)

    private suspend fun checkForSensorChange() {
        val saved = deviceStore.current() ?: return
        val selection = DeviceSelection.choose(saved, scanner.refreshBonded(), fallbackMac = null)
        if (selection?.reason != SelectionReason.SENSOR_CHANGED) return
        ble.note("New sensor detected: ${selection.device.label} (was ${saved.label})")
        deviceStore.save(selection.device)
        ble.connect(selection.device.mac)
    }

    private companion object {
        const val TAG = "SensorController"
        const val SENSOR_CHANGE_CHECK_MS = 30_000L
        const val DISPLAY_WINDOW_MS = 24 * 3_600_000L
        const val WINDOW_SLIDE_MS = 10 * 60_000L
        const val CHART_HISTORY_MS = com.example.linxlogger.ui.ChartViewport.HISTORY_MS
        private const val HOUR_MS = 3_600_000L
    }
}
