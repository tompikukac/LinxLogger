package com.example.linxlogger.upload

import android.content.Context
import com.example.linxlogger.data.ReadingDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Process-wide facade over upload settings, status and actions (built by AppContainer). */
class UploadRepository(
    private val appContext: Context,
    private val store: UploadStore,
    private val dao: ReadingDao,
    /** M17: monitoring paused (no sensor for days). */
    private val paused: Flow<Boolean> = flowOf(false),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val status: StateFlow<SyncStatus> = combine(
        store.config, store.state, dao.observePendingCount(), dao.observeOldestPending()
    ) { config, state, waiting, oldest -> SyncStatus(config, state, waiting, oldest) }
        .stateIn(scope, SharingStarted.Eagerly, SyncStatus())

    val enabled: Boolean get() = status.value.enabled

    init {
        // Nightscout removed (2026-12-07): wipe its settings and queued work once.
        scope.launch { if (store.dropNightscoutSettings()) SyncWorker.cancelAll(appContext) }
        // 15-min safety net while upload is on — except when paused (M17) with nothing waiting,
        // so a paused phone has no periodic wake-ups. Back on when unpaused.
        scope.launch {
            combine(store.config, paused, dao.observePendingCount()) { config, p, waiting ->
                when {
                    config == null -> null
                    p && waiting == 0 -> false
                    else -> true
                }
            }.distinctUntilChanged().collect { on ->
                when (on) {
                    true -> SyncWorker.schedulePeriodic(appContext)
                    false -> SyncWorker.cancelPeriodic(appContext)
                    null -> Unit
                }
            }
        }
    }

    /** Save settings. A different server ⇒ upload everything we still have again (it de-duplicates). */
    suspend fun save(config: UploadConfig) {
        val previous = store.save(config)
        if (previous != null && previous.serverUrl != config.serverUrl) dao.resetUploads()
        SyncWorker.schedulePeriodic(appContext)
        SyncWorker.runNow(appContext)
    }

    /** Turn upload off (settings removed; readings stay on the phone). */
    suspend fun disable() {
        store.clear()
        SyncWorker.cancelAll(appContext)
    }

    fun uploadNow() = SyncWorker.runNow(appContext)

    /** New readings were stored. */
    fun onNewReadings() { if (enabled) SyncWorker.nudge(appContext) }

    suspend fun currentConfig(): UploadConfig? = store.config()
}
