package com.example.linxlogger.upload

import android.content.Context
import com.example.linxlogger.data.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Process-wide facade over upload settings, status and actions (held by LinxApp). */
class UploadRepository(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = UploadStore(appContext)
    private val dao = AppDatabase.get(appContext).readingDao()

    val status: StateFlow<SyncStatus> = combine(
        store.config, store.state, dao.observePendingCount(), dao.observeOldestPending()
    ) { config, state, waiting, oldest -> SyncStatus(config, state, waiting, oldest) }
        .stateIn(scope, SharingStarted.Eagerly, SyncStatus())

    val enabled: Boolean get() = status.value.enabled

    init {
        scope.launch { if (store.config() != null) SyncWorker.schedulePeriodic(appContext) }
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

    suspend fun testConnection(config: UploadConfig): Result<String> = NightscoutUploader(config).testConnection()

    fun uploadNow() = SyncWorker.runNow(appContext)

    /** New readings were stored. */
    fun onNewReadings() { if (enabled) SyncWorker.nudge(appContext) }

    suspend fun currentConfig(): UploadConfig? = store.config()
}
