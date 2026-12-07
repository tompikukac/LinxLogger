package com.example.linxlogger.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.example.linxlogger.stats.GlucoseDelta
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.linxlogger.container
import com.example.linxlogger.MainActivity
import com.example.linxlogger.R
import androidx.compose.ui.graphics.toArgb
import com.example.linxlogger.ui.rangeColor
import com.example.linxlogger.ui.onRangeColor
import com.example.linxlogger.ui.theme.OnStale
import com.example.linxlogger.ui.theme.RangeStale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/**
 * Foreground service (type connectedDevice) that keeps the process — and with it
 * [com.example.linxlogger.SensorController] — alive while the app is in the
 * background or the screen is locked. Shows the latest reading in an ongoing,
 * silent notification.
 */
class GlucoseService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collecting = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasBluetoothPermission(this)) {
            // A connectedDevice FGS without BLUETOOTH_CONNECT would throw on Android 14+.
            Log.w(TAG, "Missing Bluetooth permission — not starting")
            stopSelf()
            return START_NOT_STICKY
        }

        val controller = application.container.controller
        val initial = NotificationContentBuilder.build(
            controller.state.value, controller.readings.value, System.currentTimeMillis(),
            controller.session.value?.status?.isSevere == true,
        )
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification(this, initial),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        )

        controller.ensureStarted()
        application.container.alarms.start()
        WatchdogAlarm.schedule(this)

        if (!collecting) {
            collecting = true
            // M17: paused (no sensor for days) ⇒ no service, no notification, no watchdog.
            // Re-read the stored flag first: right after a resume the shared flow can still hold
            // the old value for a moment.
            scope.launch {
                controller.pausedSince.filterNotNull().collect {
                    if (controller.isPaused()) {
                        Log.i(TAG, "Monitoring paused — stopping the service")
                        stop(this@GlucoseService)
                    }
                }
            }
            // A 30 s ticker refreshes "last reading N min ago" when no new data arrives.
            val ticker = flow { while (true) { emit(Unit); delay(30_000) } }
            scope.launch {
                combine(controller.state, controller.readings, controller.session, ticker) { st, rs, session, _ ->
                    NotificationContentBuilder.build(st, rs, System.currentTimeMillis(), session?.status?.isSevere == true)
                }
                    // Android drops notification updates above ~5/s per app (a backfill
                    // produces ~15/s), so the final one could be lost. Post at most one per
                    // second, always the latest.
                    .conflate()
                    .collect { show(it); delay(NOTIFY_MIN_INTERVAL_MS) }
            }
        }
        // If the system kills us, come back (onStartCommand runs again with a null intent).
        return START_STICKY
    }

    private var lastShown: NotificationContent? = null

    private fun show(content: NotificationContent) {
        if (content == lastShown) return
        val nm = NotificationManagerCompat.from(this)
        // Not allowed yet: don't remember it as shown, so it posts once the user allows it.
        if (!nm.areNotificationsEnabled()) return
        try {
            nm.notify(NOTIFICATION_ID, buildNotification(this, content))
            lastShown = content
        } catch (e: SecurityException) {
            Log.w(TAG, "No notification permission", e)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "GlucoseService"
        private const val CHANNEL_ID = "glucose"
        private const val NOTIFICATION_ID = 1
        private const val NOTIFY_MIN_INTERVAL_MS = 1_000L

        fun start(context: Context) {
            if (!hasBluetoothPermission(context)) return
            ContextCompat.startForegroundService(context, Intent(context, GlucoseService::class.java))
        }

        fun stop(context: Context) {
            WatchdogAlarm.cancel(context)
            context.container.alarms.stop()
            context.stopService(Intent(context, GlucoseService::class.java))
        }

        fun hasBluetoothPermission(context: Context): Boolean {
            val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                Manifest.permission.BLUETOOTH_CONNECT else Manifest.permission.BLUETOOTH
            return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }

        private fun createChannel(context: Context) {
            val channel = NotificationChannel(CHANNEL_ID, "Glucose", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Latest glucose reading from the Linx sensor"
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        /** Background + text colour: the measurement card's colour (range / stale grey), burgundy without a reading. */
        private fun colours(context: Context, c: NotificationContent): Pair<Int, Int> = when {
            c.grey -> RangeStale.toArgb() to OnStale.toArgb()
            c.range != null -> rangeColor(c.range).toArgb() to onRangeColor(c.range).toArgb()
            else -> ContextCompat.getColor(context, R.color.notification_burgundy) to android.graphics.Color.WHITE
        }

        private fun glucoseView(context: Context, c: NotificationContent, layout: Int = R.layout.notification_glucose) =
            RemoteViews(context.packageName, layout).apply {
                val (bg, fg) = colours(context, c)
                setInt(R.id.root, "setBackgroundColor", bg)
                setTextColor(R.id.value, fg)
                setTextColor(R.id.unit, fg)
                setTextColor(R.id.status, (fg and 0x00FFFFFF) or (0xE6 shl 24))
                if (c.bigValue != null) {
                    setTextViewText(R.id.value, c.bigValue)
                    setTextViewTextSize(R.id.value, TypedValue.COMPLEX_UNIT_SP, 34f)
                    setViewVisibility(R.id.unit, View.VISIBLE)
                } else {
                    // No reading yet: the status ("Connecting…", "Bluetooth is off") in place of the value.
                    setTextViewText(R.id.value, c.title)
                    setTextViewTextSize(R.id.value, TypedValue.COMPLEX_UNIT_SP, 16f)
                    setViewVisibility(R.id.unit, View.GONE)
                }
                setTextViewText(R.id.status, c.text)
                setViewVisibility(R.id.status, if (c.text.isEmpty()) View.GONE else View.VISIBLE)
                // 15-min change at the right edge: number + colour bar (version B).
                val delta = c.delta
                if (delta != null) {
                    val text = GlucoseDelta.text(delta)
                    setTextViewText(R.id.delta, text)
                    setTextColor(R.id.delta, fg)
                    setImageViewBitmap(R.id.delta_bar, ChangeBarBitmap.draw(context, delta))
                    setContentDescription(R.id.delta_group, "Change in 15 minutes: $text mmol/L")
                    setViewVisibility(R.id.delta_group, View.VISIBLE)
                } else {
                    setViewVisibility(R.id.delta_group, View.GONE)
                }
            }

        /** Expanded view: the folded row + last 3 h chart over the full width. */
        private fun bigView(context: Context, c: NotificationContent) =
            glucoseView(context, c, R.layout.notification_glucose_big).apply {
                val (bg, _) = colours(context, c)
                if (c.chart.size >= 2) {
                    setImageViewBitmap(R.id.chart, NotificationBitmaps.chart(context, c.chart, c.chartEndMillis, bg))
                    setViewVisibility(R.id.chart, View.VISIBLE)
                } else {
                    setViewVisibility(R.id.chart, View.GONE)
                }
            }

        private fun buildNotification(context: Context, c: NotificationContent) =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_glucose)
                // Plain title/text stay set: used for accessibility, Wear OS and as fallback.
                .setContentTitle(c.title)
                .setContentText(c.text.ifEmpty { null })
                // Big value on burgundy. Colorized backgrounds are allowed for foreground-service
                // notifications; the layout's own background covers launchers that ignore it.
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(glucoseView(context, c))
                .setCustomBigContentView(bigView(context, c))
                .setColor(colours(context, c).first)
                .setColorized(true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC) // value visible on the lock screen
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .apply {
                    if (c.whenMillis != null) setWhen(c.whenMillis).setShowWhen(true) else setShowWhen(false)
                }
                .setContentIntent(
                    PendingIntent.getActivity(
                        context, 0,
                        Intent(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
                .build()
    }
}
