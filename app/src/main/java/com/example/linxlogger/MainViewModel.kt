package com.example.linxlogger

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.linxlogger.alarm.AlarmRule
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.alarm.AlarmType
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.device.DeviceCandidate
import com.example.linxlogger.service.GlucoseService
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.UploadConfig
import com.example.linxlogger.ui.GlucoseUiState
import com.example.linxlogger.ui.SettingsUiState
import com.example.linxlogger.ui.StatsUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Thin UI layer over the process-wide [SensorController] (which keeps running in
 * [GlucoseService] when the UI is gone). Only picker visibility lives here.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val controller = application.container.controller
    private val upload = application.container.upload
    private val alarms = application.container.alarms

    val state: StateFlow<BleState> = controller.state
    val readings: StateFlow<List<GlucoseReading>> = controller.readings
    val log: StateFlow<List<String>> = controller.log
    val session: StateFlow<SessionInfo?> = controller.session
    val device: StateFlow<CgmDevice?> = controller.device
    val candidates: StateFlow<List<DeviceCandidate>> = controller.candidates
    val scanning: StateFlow<Boolean> = controller.scanning
    val sync: StateFlow<SyncStatus> = upload.status

    // ── one state per tab (M15 item 17) ──────────────────────────────────
    private fun <T> shared(flow: kotlinx.coroutines.flow.Flow<T>, initial: T): StateFlow<T> =
        flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    // ── chart beyond the 14 days in memory (2026-12-30) ──────────────────
    private val chartArchive = MutableStateFlow<com.example.linxlogger.ui.ChartArchive?>(null)
    private var chartArchiveJob: kotlinx.coroutines.Job? = null

    /**
     * The chart settled on [startMs]..[endMs] (drawn window): loads the readings there if it reaches past the 14 days
     * in memory and the loaded part doesn't cover it yet; a newer window cancels a load still running.
     */
    fun showChartWindow(startMs: Long, endMs: Long) {
        val historyFrom = System.currentTimeMillis() - com.example.linxlogger.ui.ChartViewport.HISTORY_MS
        val req = com.example.linxlogger.ui.ChartArchive.request(startMs, endMs, historyFrom, chartArchive.value) ?: return
        chartArchiveJob?.cancel()
        chartArchiveJob = viewModelScope.launch {
            try {
                chartArchive.value = controller.chartArchive(req)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MainViewModel", "Chart archive failed", e)
            }
        }
    }

    // ── M22 summary on demand (2026-12-30) ───────────────────────────────
    private val summaryMap = MutableStateFlow<Map<Int, com.example.linxlogger.ui.SummaryUiState>>(emptyMap())
    /** Computed summaries by period (days); a period is computed when Stats › Summary shows it. */
    val summary: StateFlow<Map<Int, com.example.linxlogger.ui.SummaryUiState>> = summaryMap
    private val summaryJobs = mutableMapOf<Int, kotlinx.coroutines.Job>()

    // ── M22 Stats › Ételek ────────────────────────────────────────────────
    private val mealJob = application.container.mealJob
    /** The food list from `meals.db`, rebuilt whenever a row changes. */
    val foods: StateFlow<com.example.linxlogger.stats.FoodList?> = application.container.meals.dao().observeAll()
        .map { rows ->
            com.example.linxlogger.stats.FoodStats.build(rows.map {
                com.example.linxlogger.stats.MealRow(it.noteId, it.epochMillis, it.noteText, it.metrics())
            })
        }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), null)
    private var mealRunAt = 0L

    /** Evaluates new / edited meals (at most once a minute) — when the Ételek or Summary page is shown. */
    fun refreshMeals() {
        val now = System.currentTimeMillis()
        if (now - mealRunAt < 60_000) return
        mealRunAt = now
        viewModelScope.launch {
            try { mealJob.run() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MainViewModel", "Meal responses failed", e)
            }
        }
    }

    /** Computes the summary of the last [days] days unless one less than 5 min old is there (or [force]). */
    fun loadSummary(days: Int, force: Boolean = false) {
        val now = System.currentTimeMillis()
        val cached = summaryMap.value[days]
        if (!force && cached != null && now - cached.computedAtMs < SUMMARY_FRESH_MS) return
        if (summaryJobs[days]?.isActive == true) return
        summaryJobs[days] = viewModelScope.launch {
            try {
                val day = com.example.linxlogger.stats.Summary.DAY_MS
                val points = controller.summaryPoints(now - 2 * days * day, now + 1)
                val notes = notesRepo.notes.first().map {
                    com.example.linxlogger.stats.SummaryNote(it.epochMillis, it.text, com.example.linxlogger.notes.NoteCategory.of(it.category), it.bgMgdl, it.id)
                }
                val state = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val d = com.example.linxlogger.stats.Summary.compute(points, notes, now, java.time.ZoneId.systemDefault(), days)
                    com.example.linxlogger.ui.SummaryUiState(
                        days, now, d,
                        com.example.linxlogger.stats.SummaryText.findings(d),
                        com.example.linxlogger.stats.SummaryShare.text(d, java.util.TimeZone.getDefault()),
                    )
                }
                summaryMap.value = summaryMap.value + (days to state)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MainViewModel", "Summary failed", e)
            }
        }
    }

    val glucoseUi: StateFlow<GlucoseUiState> = shared(
        combine(
            combine(controller.state, controller.readings, controller.session, controller.storedCount, upload.status) { st, r, se, n, sy ->
                GlucoseUiState(state = st, readings = r, session = se, storedCount = n, sync = sy)
            },
            controller.averages,
            combine(controller.chartHistory, chartArchive, controller.oldestReading) { h, a, o -> Triple(h, a, o) },
            controller.pausedSince,
        ) { base, avg, (history, archive, oldest), paused ->
            base.copy(averages = avg, chartHistory = history, pausedSince = paused, chartArchive = archive, oldestReadingMs = oldest)
        },
        GlucoseUiState(controller.state.value, controller.readings.value, controller.session.value,
            controller.storedCount.value, upload.status.value, controller.averages.value),
    )

    val statsUi: StateFlow<StatsUiState> = shared(
        combine(controller.variability, controller.agp, controller.tir) { v, a, t -> StatsUiState(v, a, t) },
        StatsUiState(controller.variability.value, controller.agp.value, controller.tir.value),
    )

    val settingsUi: StateFlow<SettingsUiState> = shared(
        combine(
            combine(controller.state, controller.device, controller.session, controller.storage, upload.status) { st, d, se, sto, sy ->
                SettingsUiState(state = st, device = d, session = se, storage = sto, sync = sy)
            },
            alarms.settings,
            controller.readings,
            controller.log,
            combine(controller.pausedSince, controller.pauseAfterDays) { p, d -> p to d },
        ) { base, al, r, log, (paused, days) ->
            base.copy(
                alarmSettings = al, lastReadingMillis = r.lastOrNull()?.epochMillis, logCount = log.size,
                pausedSince = paused, pauseAfterDays = days,
            )
        },
        SettingsUiState(),
    )


    // ── notes (2026-12-17) ───────────────────────────────────────────────
    private val notesRepo = application.container.notes

    /** All notes, newest first, with the glucose value at their time and whether they still wait for upload. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val notes: StateFlow<List<com.example.linxlogger.notes.NoteRow>> = shared(
        combine(notesRepo.notes, upload.status) { list, sync -> list to sync.enabled }
            .mapLatest { (list, uploading) ->
                list.map { com.example.linxlogger.notes.NoteRow(it, notesRepo.glucoseAt(it.epochMillis), uploading && it.uploadedAt == null) }
            },
        emptyList(),
    )

    fun saveNote(id: Long?, epochMillis: Long, text: String, category: com.example.linxlogger.notes.NoteCategory? = null, bgMgdl: Double? = null) {
        viewModelScope.launch {
            if (id == null) notesRepo.add(epochMillis, text, category, bgMgdl) else notesRepo.edit(id, epochMillis, text, category, bgMgdl)
        }
    }

    /** Deleted at once; the copy goes to [undoDelete] if the user taps Undo. */
    suspend fun deleteNote(id: Long): com.example.linxlogger.data.NoteEntity? = notesRepo.delete(id)
    fun undoDelete(note: com.example.linxlogger.data.NoteEntity) { viewModelScope.launch { notesRepo.undo(note) } }
    suspend fun glucoseAt(epochMillis: Long): Double? = notesRepo.glucoseAt(epochMillis)

    val alarmSettings: StateFlow<AlarmSettings?> = alarms.settings
    fun setAlarmRule(type: AlarmType, rule: AlarmRule) = alarms.setRule(type, rule)
    fun testAlarm() = alarms.test()
    fun testWatchAlert() = alarms.testWatch()
    /** M20b-1: a watch with the LinxLogger watch app is reachable. */
    val watchConnected: StateFlow<Boolean> = application.container.watch.connected

    private val _showPicker = MutableStateFlow(false)
    val showPicker: StateFlow<Boolean> = _showPicker

    private var autoStarted = false

    /**
     * On launch (permissions granted): connect unless the user explicitly pressed
     * Disconnect last time. If the service is already running, this just attaches.
     */
    fun autoStartOnce() {
        if (autoStarted) return
        autoStarted = true
        // Already running (service started at boot, or app reopened from the notification):
        // just make sure the service is up — reconnecting would drop a working link.
        if (controller.isStarted) return GlucoseService.start(getApplication())
        viewModelScope.launch {
            if (controller.isMonitoringEnabled() == false) return@launch
            // M17: paused ⇒ only resume when the Linx app has a usable sensor; otherwise stay quiet.
            if (controller.isPaused()) checkResume() else connect()
        }
    }

    /** M17: paused ⇒ resume (and start the service) if the Linx app connected a usable sensor. */
    fun checkResume() {
        viewModelScope.launch { if (controller.tryResume()) GlucoseService.start(getApplication()) }
    }

    fun setPauseAfterDays(days: Int) = controller.setPauseAfterDays(days)

    fun saveUpload(config: UploadConfig) { viewModelScope.launch { upload.save(config) } }
    fun disableUpload() { viewModelScope.launch { upload.disable() } }
    fun uploadNow() = upload.uploadNow()
    suspend fun testUpload(config: UploadConfig): Result<String> = upload.testConnection(config)

    /** Connect button / permissions just granted. */
    fun connect() {
        controller.start(onNeedsChoice = ::openPicker)
        GlucoseService.start(getApplication())
    }

    /** Disconnect button: stops monitoring and the background service. */
    fun disconnect() {
        controller.stop()
        GlucoseService.stop(getApplication())
    }

    fun refreshNow() = controller.refreshNow()

    fun openPicker() {
        _showPicker.value = true
        controller.startScan()
    }

    fun closePicker() {
        controller.stopScan()
        _showPicker.value = false
    }

    fun rescan() = controller.startScan()

    fun selectDevice(device: CgmDevice) {
        closePicker()
        if (controller.selectDevice(device)) GlucoseService.start(getApplication())
    }

    fun onPermissionsDenied() =
        controller.reportError("Bluetooth permission denied — grant it in Settings › Apps › LinxLogger")

    override fun onCleared() {
        super.onCleared()
        controller.stopScan()
        // The connection itself belongs to SensorController/GlucoseService and keeps running.
    }

    private companion object {
        /** A summary is recomputed when shown again after this long (new readings, edited notes). */
        const val SUMMARY_FRESH_MS = 5 * 60_000L
    }
}
