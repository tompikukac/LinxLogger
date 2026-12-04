package com.example.linxlogger.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.example.linxlogger.LinxApp

/**
 * Safety net for deep sleep / Doze. Handler timers (poll fallback, reconnect backoff)
 * freeze while the CPU sleeps; normally the sensor's own BLE traffic (F003 tick,
 * reconnects) wakes us anyway. If that ever stops, this inexact alarm — which Doze
 * still delivers (`setAndAllowWhileIdle`, no exact-alarm permission needed) — wakes
 * us every ~[INTERVAL_MS] to poll or reconnect. It re-arms itself while monitoring.
 */
object WatchdogAlarm {

    private const val INTERVAL_MS = 5 * 60_000L
    private const val REQUEST_CODE = 42

    fun schedule(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + INTERVAL_MS,
            pendingIntent(context)
        )
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pendingIntent(context))
    }

    private fun pendingIntent(context: Context) = PendingIntent.getBroadcast(
        context, REQUEST_CODE, Intent(context, Receiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val controller = (context.applicationContext as LinxApp).controller
            if (!controller.isStarted) return  // user pressed Disconnect — let it lapse
            Log.d("WatchdogAlarm", "Watchdog fired")
            controller.onWatchdog()
            schedule(context)
        }
    }
}
