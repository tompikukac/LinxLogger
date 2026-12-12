package com.example.linxlogger.alarm

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.core.content.ContextCompat
import com.example.linxlogger.MainActivity
import com.example.linxlogger.R

/**
 * Alarm notifications: one channel per kind (the user can change sound/vibration per
 * channel in Android's settings), importance HIGH, separate from the silent ongoing
 * "glucose" notification. Urgent low uses the alarm sound + alarm audio stream, repeats
 * its sound until touched (insistent) and opens [AlarmActivity] over the lock screen.
 */
class AlarmNotifier(private val context: Context) {

    private val nm get() = NotificationManagerCompat.from(context)

    fun createChannels() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val alarmAudio = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val eventAudio = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        fun channel(id: String, name: String, description: String, urgent: Boolean) =
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
                this.description = description
                enableVibration(true)
                vibrationPattern = if (urgent) longArrayOf(0, 800, 400, 800, 400, 800) else longArrayOf(0, 400, 250, 400)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                if (urgent) {
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), alarmAudio)
                    // Honoured only where the user/system allows it (channel setting "Override Do Not Disturb").
                    setBypassDnd(true)
                } else {
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), eventAudio)
                }
            }
        manager.createNotificationChannels(listOf(
            channel(CH_URGENT_LOW, "Urgent low alarm", "LinxLogger: glucose below the urgent-low threshold", urgent = true),
            channel(CH_LOW, "Low alarm", "LinxLogger: glucose below the low threshold", urgent = false),
            channel(CH_HIGH, "High alarm", "LinxLogger: glucose above the high threshold", urgent = false),
            channel(CH_SIGNAL, "Signal loss alarm", "LinxLogger: no new reading for a while", urgent = false),
            channel(CH_TREND, "Rapid change alarm", "LinxLogger: glucose falling or rising fast", urgent = false),
        ))
    }

    /**
     * Show (or refresh) the alarm for [type]. [alert] = sound/vibrate now; false = silent update.
     * Local only: the watch gets alarms from our watch app instead (M20b-1) — never twice.
     * Returns false if notifications are blocked.
     */
    fun show(type: AlarmType, text: String, color: Int, snoozeMin: Int, alert: Boolean): Boolean {
        if (!canNotify()) return false
        val builder = NotificationCompat.Builder(context, channelOf(type))
            .setSmallIcon(R.drawable.ic_stat_glucose)
            .setContentTitle(AlarmText.title(type))
            .setContentText(text)
            .setColor(color)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(!alert)
            .setSilent(!alert)
            .setAutoCancel(false)
            .setLocalOnly(true)
            .setContentIntent(openApp())
            // Swiping it away counts as a snooze — it comes back if still out of range.
            .setDeleteIntent(actionIntent(type, AlarmActionReceiver.ACTION_DISMISSED))
            .addAction(0, "Snooze $snoozeMin min", actionIntent(type, AlarmActionReceiver.ACTION_SNOOZE))
        if (type == AlarmType.URGENT_LOW && alert) builder.setFullScreenIntent(fullScreen(type), true)
        val notification = builder.build()
        if (type == AlarmType.URGENT_LOW && alert) notification.flags = notification.flags or Notification.FLAG_INSISTENT
        return post(idOf(type), notification)
    }

    fun cancel(type: AlarmType) = nm.cancel(idOf(type))

    /** "Test alarm" in Settings: the urgent-low channel's sound, once, gone after 30 s. */
    fun test(): Boolean {
        if (!canNotify()) return false
        val notification = NotificationCompat.Builder(context, CH_URGENT_LOW)
            .setSmallIcon(R.drawable.ic_stat_glucose)
            .setContentTitle("LinxLogger · Test alarm")
            .setContentText("This is how an urgent-low alarm sounds.")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
            .setTimeoutAfter(30_000)
            .setLocalOnly(true)
            .setContentIntent(openApp())
            .build()
        return post(TEST_ID, notification)
    }

    fun canNotify(): Boolean {
        if (!nm.areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    /** Android 14+: full-screen alarms need the user's OK (Settings › Special access). */
    fun canUseFullScreen(): Boolean =
        Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private fun post(id: Int, notification: Notification): Boolean = try {
        nm.notify(id, notification); true
    } catch (e: SecurityException) {
        Log.w(TAG, "No notification permission", e); false
    }

    private fun openApp() = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun fullScreen(type: AlarmType) = PendingIntent.getActivity(
        context, 300 + type.ordinal,
        Intent(context, AlarmActivity::class.java)
            .putExtra(AlarmActionReceiver.EXTRA_TYPE, type.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun actionIntent(type: AlarmType, action: String) = PendingIntent.getBroadcast(
        context, (if (action == AlarmActionReceiver.ACTION_SNOOZE) 200 else 250) + type.ordinal,
        Intent(context, AlarmActionReceiver::class.java)
            .setAction(action)
            .putExtra(AlarmActionReceiver.EXTRA_TYPE, type.name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    companion object {
        private const val TAG = "AlarmNotifier"
        const val CH_URGENT_LOW = "alarm_urgent_low"
        const val CH_LOW = "alarm_low"
        const val CH_HIGH = "alarm_high"
        const val CH_SIGNAL = "alarm_signal_loss"
        const val CH_TREND = "alarm_trend"
        private const val TEST_ID = 199

        fun idOf(type: AlarmType) = 100 + type.ordinal

        fun channelOf(type: AlarmType) = when (type) {
            AlarmType.URGENT_LOW -> CH_URGENT_LOW
            AlarmType.LOW -> CH_LOW
            AlarmType.HIGH -> CH_HIGH
            AlarmType.SIGNAL_LOSS -> CH_SIGNAL
            AlarmType.FALLING_FAST, AlarmType.RISING_FAST -> CH_TREND
        }

        /** The app's notification settings (all alarm channels listed there). */
        fun soundSettingsIntent(context: Context): Intent =
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

        /** Android 14+: let the user allow full-screen alarms. */
        fun fullScreenSettingsIntent(context: Context): Intent =
            if (Build.VERSION.SDK_INT >= 34)
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, "package:${context.packageName}".toUri())
            else soundSettingsIntent(context)
    }
}
