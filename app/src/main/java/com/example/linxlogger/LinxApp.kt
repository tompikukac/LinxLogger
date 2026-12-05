package com.example.linxlogger

import android.app.Application
import com.example.linxlogger.alarm.GlucoseAlarms
import com.example.linxlogger.data.RetentionWorker
import com.example.linxlogger.upload.UploadRepository

/** Holds the process-wide [SensorController], [UploadRepository] and [GlucoseAlarms] so they survive activities. */
class LinxApp : Application() {
    val upload: UploadRepository by lazy { UploadRepository(this) }
    val controller: SensorController by lazy { SensorController(this, upload) }
    /** M11: low/high alarms; started and stopped with the foreground service. */
    val alarms: GlucoseAlarms by lazy { GlucoseAlarms(this) }

    override fun onCreate() {
        super.onCreate()
        // Keep the database bounded (M9): daily, plus once per process start.
        RetentionWorker.schedule(this)
        upload  // M10b: status flows + 15-min upload safety net when configured
    }
}
