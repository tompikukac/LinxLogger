package com.example.linxlogger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Debug builds only: `adb shell am broadcast -a com.example.linxlogger.DIAGNOSE -n <pkg>/com.example.linxlogger.DiagnoseReceiver`
 * asks the sensor for its record count and all records (read-only RACP report requests);
 * with `--ei from N` a single "records ≥ N" request instead.
 * Protected by the DUMP permission, which only the shell/system hold.
 */
class DiagnoseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val from = if (intent.hasExtra("from")) intent.getIntExtra("from", 0) else null
        context.container.controller.diagnose(from)
    }
}
