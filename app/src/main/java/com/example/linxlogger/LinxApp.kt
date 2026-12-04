package com.example.linxlogger

import android.app.Application
import com.example.linxlogger.data.RetentionWorker

/** Holds the process-wide [SensorController] so it survives activities. */
class LinxApp : Application() {
    val controller: SensorController by lazy { SensorController(this) }

    override fun onCreate() {
        super.onCreate()
        // Keep the database bounded (M9): daily, plus once per process start.
        RetentionWorker.schedule(this)
    }
}
