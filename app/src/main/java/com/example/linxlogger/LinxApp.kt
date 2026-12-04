package com.example.linxlogger

import android.app.Application
import com.example.linxlogger.data.RetentionWorker
import com.example.linxlogger.upload.UploadRepository

/** Holds the process-wide [SensorController] and [UploadRepository] so they survive activities. */
class LinxApp : Application() {
    val upload: UploadRepository by lazy { UploadRepository(this) }
    val controller: SensorController by lazy { SensorController(this, upload) }

    override fun onCreate() {
        super.onCreate()
        // Keep the database bounded (M9): daily, plus once per process start.
        RetentionWorker.schedule(this)
        upload  // M10b: status flows + 15-min upload safety net when configured
    }
}
