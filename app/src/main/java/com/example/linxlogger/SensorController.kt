package com.example.linxlogger

import android.content.Context
import android.util.Log
import com.example.linxlogger.ble.BleManager
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.data.AppDatabase
import com.example.linxlogger.data.ReadingEntity
import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.device.DeviceCandidate
import com.example.linxlogger.device.DeviceScanner
import com.example.linxlogger.device.DeviceSelection
import com.example.linxlogger.device.DeviceStore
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
 * Process-wide owner of the sensor connection. Lives in [LinxApp] so it outlives
 * activities; [GlucoseService] keeps the process alive in the background.
 * Everything runs on the main thread.
 */
/** Stored rows: per-minute readings (≤ 14 days), hourly (≤ 60 days) and daily aggregates. */
data class StorageStats(val raw: Int, val hourly: Int, val daily: Int)

@OptIn(ExperimentalCoroutinesApi::class)
class SensorController(context: Context, private val upload: UploadRepository) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val bleManager = BleManager(appContext)
    private val deviceStore = DeviceStore(appContext)
    private val scanner = DeviceScanner(appContext)
    private val database = AppDatabase.get(appContext)
    private val readingDao = database.readingDao()
    private val retentionDao = database.retentionDao()

    val state: StateFlow<BleState> = bleManager.state
    val log: StateFlow<List<String>> = bleManager.log
    val session: StateFlow<SessionInfo?> = bleManager.session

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
                        retentionDao.hourlyMoments(from, now + 1) + retentionDao.dailyMoments(from, now + 1)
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

    /** AGP tab: profiles for 14 / 30 / 90 days from the raw readings; start + every 10 min. */
    val agp: StateFlow<Map<Int, com.example.linxlogger.stats.AgpResult>?> =
        flow { while (true) { emit(Unit); delay(WINDOW_SLIDE_MS) } }
            .mapLatest {
                val now = System.currentTimeMillis()
                val zone = ZoneId.systemDefault()
                try {
                    val days = com.example.linxlogger.stats.Agp.PERIOD_DAYS
                    val points = retentionDao.rawPoints(now - days.max() * 24 * 3_600_000L, now + 1)
                    days.associateWith { com.example.linxlogger.stats.Agp.compute(points, now, zone, it) }
                } catch (e: Exception) {
                    Log.w(TAG, "AGP failed", e)
                    emptyMap()
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** Total readings stored on the phone (all sessions). */
    val storedCount: StateFlow<Int> = readingDao.observeCount().stateIn(scope, SharingStarted.Eagerly, 0)

    /** Rows per retention tier (Settings → Storage). */
    val storage: StateFlow<StorageStats> = combine(
        storedCount, retentionDao.observeHourlyCount(), retentionDao.observeDailyCount()
    ) { raw, hourly, daily -> StorageStats(raw, hourly, daily) }
        .stateIn(scope, SharingStarted.Eagerly, StorageStats(0, 0, 0))

    /** The sensor we're using (persisted). */
    val device: StateFlow<CgmDevice?> = deviceStore.saved.stateIn(scope, SharingStarted.Eagerly, null)

    val candidates: StateFlow<List<DeviceCandidate>> = scanner.candidates
    val scanning: StateFlow<Boolean> = scanner.scanning

    /** True once [start] has run in this process (so the service/activity don't double-start). */
    var isStarted = false
        private set

    init {
        // Persist every new record. Duplicates (backfill overlap) are ignored by the primary key.
        bleManager.recordSink = { session, mac, records ->
            val now = System.currentTimeMillis()
            val rows = records.map { ReadingEntity.from(it, session, mac, now) }
            scope.launch {
                // -1 = already stored (backfill overlap); upload only when something is new.
                if (readingDao.insertAll(rows).any { it != -1L }) upload.onNewReadings()
            }
        }
        // Resume polling after the newest stored record instead of re-downloading, so
        // gaps of any length (up to 24 h) are filled. BleManager waits for this answer.
        bleManager.storedOffsetLookup = { start, done ->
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
                if (st is BleState.SessionEnded || st is BleState.WaitingForSensor) checkForSensorChange()
            }
        }
    }

    /** Whether the user wants monitoring on (survives restarts; read by the boot receiver). */
    suspend fun isMonitoringEnabled() = deviceStore.monitoringEnabled()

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
            val candidates = scanner.refreshBonded()
            val saved = deviceStore.current()
            val selection = DeviceSelection.choose(saved, candidates, BuildConfig.LINX_DEVICE_MAC)
            if (selection == null) {
                bleManager.note("No sensor selected — choose one")
                onNeedsChoice()
                return@launch
            }
            // Fill in the name if we only knew the MAC (e.g. saved from the BuildConfig fallback)
            val device = candidates.firstOrNull { it.device.mac.equals(selection.device.mac, true) }
                ?.device ?: selection.device
            bleManager.note(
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
                bleManager.showSessionEnded(device.mac, end)
                return@launch
            }
            bleManager.connect(device.mac)
        }
    }

    /** User pressed Disconnect: stop monitoring until they connect again (also across reboots). */
    fun stop() {
        isStarted = false
        bleManager.disconnect()
        scope.launch { deviceStore.setMonitoringEnabled(false) }
    }

    fun refreshNow() = bleManager.refreshNow()

    /** Doze-safe watchdog alarm fired (see WatchdogAlarm). */
    fun onWatchdog() = bleManager.onWatchdog()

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
            deviceStore.save(device)
            bleManager.note("Selected sensor ${device.label}")
            bleManager.connect(device.mac)
        }
        return true
    }

    fun reportError(message: String) = bleManager.reportError(message)
    fun note(message: String) = bleManager.note(message)

    private suspend fun checkForSensorChange() {
        val saved = deviceStore.current() ?: return
        val selection = DeviceSelection.choose(saved, scanner.refreshBonded(), fallbackMac = null)
        if (selection?.reason != SelectionReason.SENSOR_CHANGED) return
        bleManager.note("New sensor detected: ${selection.device.label} (was ${saved.label})")
        deviceStore.save(selection.device)
        bleManager.connect(selection.device.mac)
    }

    private companion object {
        const val TAG = "SensorController"
        const val SENSOR_CHANGE_CHECK_MS = 30_000L
        const val DISPLAY_WINDOW_MS = 24 * 3_600_000L
        const val WINDOW_SLIDE_MS = 10 * 60_000L
    }
}
