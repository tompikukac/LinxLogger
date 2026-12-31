package com.example.linxlogger.data

import com.example.linxlogger.container
import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Runs [RetentionJob]: daily, and once at app start (see [schedule]). */
class RetentionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        // Upload set up (M10b) ⇒ keep readings that haven't reached the server raw (≤ 60 days).
        val c = applicationContext.container
        // M22: evaluate meals first, while their raw readings still exist.
        try {
            val m = c.mealJob.run()
            if (m.evaluated + m.removed > 0) Log.i(TAG, "Meals: ${m.evaluated} evaluated, ${m.removed} removed")
        } catch (e: Exception) {
            Log.w(TAG, "Meal responses failed", e)
        }
        val keepUnuploaded = c.uploadStore.config() != null
        val r = RetentionJob(c.database.retentionDao(), keepUnuploaded = keepUnuploaded).run()
        if (r.hoursRolledUp > 0) {
            Log.i(TAG, "Retention: ${r.rawDeleted} readings → ${r.hoursRolledUp} hourly")
        } else Log.d(TAG, "Retention: nothing to do")
        Result.success()
    } catch (e: Exception) {
        Log.w(TAG, "Retention failed", e)
        Result.retry()
    }

    companion object {
        private const val TAG = "Retention"
        private const val PERIODIC = "retention-daily"
        private const val ON_START = "retention-on-start"

        /** Idempotent: keeps an existing daily schedule; the on-start run replaces a pending one. */
        fun schedule(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.enqueueUniquePeriodicWork(
                PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RetentionWorker>(1, TimeUnit.DAYS).build()
            )
            wm.enqueueUniqueWork(
                ON_START, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<RetentionWorker>().build()
            )
        }
    }
}
