package com.example.linxlogger

import android.app.Application
import com.example.linxlogger.data.RetentionWorker

/** Holds the [AppContainer] so the controller, upload and alarms survive activities. */
class LinxApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        // Keep the database bounded (M9): daily, plus once per process start.
        RetentionWorker.schedule(this)
        container.upload  // M10b: status flows + 15-min upload safety net when configured
    }
}
