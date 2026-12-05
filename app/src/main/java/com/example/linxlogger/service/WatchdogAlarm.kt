package com.example.linxlogger.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.example.linxlogger.LinxApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
            if (controller.isStarted) {
                Log.d(TAG, "Watchdog fired")
                controller.onWatchdog()
                // Doze: the alarms' 30 s ticker is frozen — signal loss / snooze end are checked here.
                (context.applicationContext as LinxApp).alarms.evaluateNow()
                schedule(context)
                return
            }
            // Fresh process: Android killed the app and didn't restart the service.
            // The persisted monitoring flag (not the in-memory state) decides.
            val pending = goAsync()
            CoroutineScope(Dispatchers.Main).launch {
                try {
                    if (controller.isMonitoringEnabled() == true) {
                        Log.i(TAG, "Watchdog: app was not running — restarting monitoring")
                        try {
                            GlucoseService.start(context)
                        } catch (e: IllegalStateException) {
                            // Background foreground-service start refused (should not happen
                            // while on the battery allowlist). Keep trying every interval.
                            Log.w(TAG, "Could not restart the service", e)
                        }
                        schedule(context)
                    }
                    // false = user pressed Disconnect, null = never set up: let it lapse.
                } finally {
                    pending.finish()
                }
            }
        }

        private companion object { const val TAG = "WatchdogAlarm" }
    }
}
