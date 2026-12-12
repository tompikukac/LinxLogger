package com.example.linxlogger.wear

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

/**
 * M20b-1: alarms the phone sends (path "/alert") shown as the watch's own notification with vibration —
 * Galaxy Wearable never forwards the phone app's notifications because this watch app exists.
 * One notification per alarm type; the phone re-sends repeats (buzz again) and "/alert/clear" removes it.
 * Snooze (when the phone gave a snooze time) goes back to the phone; swiping it away only dismisses it here.
 */
object AlertNotifier {
    private const val TAG = "AlertNotifier"
    private const val CH_ALERT = "alert"
    private const val CH_URGENT = "alert_urgent"
    /** Same names as the phone's AlarmType + "TEST"; position = notification id. */
    private val TYPES = listOf("URGENT_LOW", "LOW", "HIGH", "SIGNAL_LOSS", "FALLING_FAST", "RISING_FAST", "TEST")

    data class Alert(val type: String, val title: String, val text: String, val urgent: Boolean, val timeMillis: Long, val snoozeMin: Int)

    fun idOf(type: String) = 100 + TYPES.indexOf(type).let { if (it < 0) TYPES.size else it }

    fun canNotify(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() &&
            (android.os.Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun channels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: String, pattern: LongArray) =
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
                description = "LinxLogger alarms from the phone"
                enableVibration(true)
                vibrationPattern = pattern
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        nm.createNotificationChannels(listOf(
            channel(CH_ALERT, "Alarms", longArrayOf(0, 500, 250, 500)),
            channel(CH_URGENT, "Urgent low alarm", longArrayOf(0, 1000, 300, 1000, 300, 1000, 300, 1000)),
        ))
    }

    fun show(context: Context, a: Alert) {
        if (!canNotify(context)) { Log.w(TAG, "Notifications not allowed — alert ${a.type} not shown"); return }
        channels(context)
        val builder = Notification.Builder(context, if (a.urgent) CH_URGENT else CH_ALERT)
            .setSmallIcon(R.drawable.ic_glucose)
            .setContentTitle(a.title)
            .setContentText(a.text)
            .setWhen(a.timeMillis)
            .setShowWhen(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
        if (a.type == "TEST") builder.setTimeoutAfter(60_000)
        if (a.snoozeMin > 0) {
            val intent = Intent(context, AlertActionReceiver::class.java)
                .setAction(AlertActionReceiver.ACTION_SNOOZE)
                .putExtra(AlertActionReceiver.EXTRA_TYPE, a.type)
            val pi = PendingIntent.getBroadcast(context, idOf(a.type), intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(Notification.Action.Builder(null, "Snooze ${a.snoozeMin} min", pi).build())
        }
        try {
            context.getSystemService(NotificationManager::class.java).notify(idOf(a.type), builder.build())
        } catch (e: SecurityException) {
            Log.w(TAG, "No notification permission", e)
        }
    }

    fun cancel(context: Context, type: String) =
        context.getSystemService(NotificationManager::class.java).cancel(idOf(type))
}
