package com.example.linxlogger.upload

import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything the UI shows about uploading. */
data class SyncStatus(
    val config: UploadConfig? = null,
    val state: SyncState = SyncState(),
    val waiting: Int = 0,
    val oldestWaitingAt: Long? = null,
) {
    val enabled: Boolean get() = config != null
    val blocked: Boolean get() = config != null && state.blockedConfig == config.fingerprint
}

/** Status line text (pure, unit-tested). */
object SyncStatusText {
    fun line(s: SyncStatus, nowMillis: Long, locale: Locale = Locale.getDefault()): String {
        if (!s.enabled) return "Server upload off — set it up in Settings"
        val n = NumberFormat.getIntegerInstance(locale).format(s.waiting)
        val since = s.oldestWaitingAt?.let { " since ${dayOrTime(it, nowMillis, locale)}" } ?: ""
        return when {
            s.blocked -> "${s.state.lastError} · $n waiting"
            s.state.lastError != null && s.state.unreachable && s.waiting > 0 -> "Server not reachable · $n waiting$since"
            s.state.lastError != null && s.waiting > 0 -> "${s.state.lastError} · $n waiting$since"
            s.state.lastSyncedAt == null -> if (s.waiting > 0) "Not uploaded yet · $n waiting" else "Nothing to upload yet"
            else -> "Server: synced ${dayOrTime(s.state.lastSyncedAt, nowMillis, locale)} · $n waiting"
        }
    }

    /** "23:42" today, "3 Dec" otherwise. */
    fun dayOrTime(millis: Long, nowMillis: Long, locale: Locale): String {
        val day = SimpleDateFormat("yyyyMMdd", locale)
        return if (day.format(Date(millis)) == day.format(Date(nowMillis))) SimpleDateFormat("HH:mm", locale).format(Date(millis))
        else SimpleDateFormat("d MMM", locale).format(Date(millis))
    }

    /** Problem worth highlighting (red) — "not reachable" is normal away from home. */
    fun isProblem(s: SyncStatus) = s.enabled && s.state.lastError != null && !s.state.unreachable
}
