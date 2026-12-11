package com.example.linxlogger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Debug builds only (M20a): `adb shell am broadcast -a com.example.linxlogger.WATCH_TEST -n <pkg>/com.example.linxlogger.WatchTestReceiver --es text "7.2↗"`
 * sends that text to the watch complication now, as a fresh reading (default "5.5→"). Protected by DUMP (shell/system only).
 */
class WatchTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        context.container.watch.sendTest(intent.getStringExtra("text") ?: "5.5→")
    }
}
