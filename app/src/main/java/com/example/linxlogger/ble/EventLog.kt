package com.example.linxlogger.ble

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The event log shown in Settings → Sensor (last [MAX] lines), also mirrored to logcat. */
class EventLog(private val tag: String = "BleManager", private val logcat: Boolean = true) {
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines

    fun add(message: String) {
        if (logcat) Log.d(tag, message)
        _lines.value = (_lines.value + message).takeLast(MAX)
    }

    /** Logcat only (too chatty for the on-screen log). */
    fun debug(message: String) {
        if (logcat) Log.d(tag, message)
    }

    companion object { const val MAX = 300 }
}
