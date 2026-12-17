package com.example.linxlogger.upload

import com.example.linxlogger.container
import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.linxlogger.ble.Trend
import com.example.linxlogger.data.ReadingDao
import com.example.linxlogger.data.ReadingEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/**
 * Uploads everything not yet uploaded, oldest first, in batches of [BATCH], until
 * nothing is left or the server fails. Rows are marked uploaded only after a 2xx.
 * Server unreachable (away from home) ⇒ retry with backoff — not an error.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = lock.withLock {
        val store = applicationContext.container.uploadStore
        val config = store.config() ?: return Result.success()          // upload not set up
        val force = inputData.getBoolean(KEY_FORCE, false)
        if (!force && store.state().blockedConfig == config.fingerprint) {
            return Result.success()  // permanent error (e.g. wrong token) — wait for a new config or "Upload now"
        }
        val uploader = Uploaders.create(config)
        val db = applicationContext.container.database
        // Readings first, then the notes (2026-12-17) — the notes only when the server took the readings.
        val outcome = sync(db.readingDao(), uploader).let { r ->
            if (r == UploadResult.Success) NoteSync.sync(db.noteDao(), uploader) { n -> if (n > 0) Log.i(TAG, "Uploaded $n note change(s)") } else r
        }
        val now = System.currentTimeMillis()
        when (outcome) {
            UploadResult.Success -> { store.recordSuccess(now); Result.success() }
            is UploadResult.Unreachable, is UploadResult.RetryableError -> {
                store.recordFailure(outcome, now, config); Result.retry()
            }
            is UploadResult.PermanentError -> { store.recordFailure(outcome, now, config); Result.failure() }
        }
    }

    companion object {
        private const val TAG = "SyncWorker"
        const val BATCH = 500
        private const val KEY_FORCE = "force"
        private const val NOW = "sync-now"
        private const val PERIODIC = "sync-periodic"
        private val lock = Mutex()

        /** Upload all pending rows via [uploader]. Pure enough to drive from tests. */
        suspend fun sync(dao: ReadingDao, uploader: GlucoseUploader): UploadResult {
            var uploaded = 0
            while (true) {
                val pending = dao.pendingUpload(BATCH)
                if (pending.isEmpty()) break
                val batch = UploadBatch.prepare(pending, trendContext(dao, pending))
                val now = System.currentTimeMillis()
                markAll(dao, batch.skipped, ReadingEntity.SKIPPED)
                if (batch.items.isEmpty()) continue
                when (val r = uploader.upload(batch.items)) {
                    UploadResult.Success -> { markAll(dao, batch.sent, now); uploaded += batch.items.size }
                    else -> {
                        Log.i(TAG, "Upload stopped after $uploaded: $r")  // never contains the token
                        return r
                    }
                }
            }
            if (uploaded > 0) Log.i(TAG, "Uploaded $uploaded reading(s)")
            return UploadResult.Success
        }

        private suspend fun trendContext(dao: ReadingDao, pending: List<ReadingEntity>) =
            pending.groupBy { it.sessionStartMillis }.flatMap { (session, rows) ->
                dao.sessionRange(session, rows.minOf { it.timeOffsetMin } - Trend.WINDOW_MIN, rows.maxOf { it.timeOffsetMin })
            }

        private suspend fun markAll(dao: ReadingDao, rows: List<ReadingEntity>, at: Long) =
            rows.groupBy { it.sessionStartMillis }.forEach { (session, r) ->
                r.map { it.timeOffsetMin }.chunked(500).forEach { dao.markUploaded(session, it, at) }
            }

        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        private fun request(force: Boolean) = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(workDataOf(KEY_FORCE to force))
            .build()

        /** New readings stored: upload soon. Keeps an already queued/backing-off run. */
        fun nudge(context: Context) =
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request(false))

        /** "Upload now" / config saved: run right away, even after a permanent error. */
        fun runNow(context: Context) =
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, request(true))

        /** Safety net every 15 min (e.g. back home after the backoff grew long). */
        fun schedulePeriodic(context: Context) =
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(network).build()
            )

        /** M17: paused with nothing left to upload ⇒ no 15-min wake-ups. */
        fun cancelPeriodic(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)

        fun cancelAll(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NOW)
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        }
    }
}
