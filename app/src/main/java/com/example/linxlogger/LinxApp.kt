package com.example.linxlogger

import android.app.Application

/** Holds the process-wide [SensorController] so it survives activities. */
class LinxApp : Application() {
    val controller: SensorController by lazy { SensorController(this) }
}
