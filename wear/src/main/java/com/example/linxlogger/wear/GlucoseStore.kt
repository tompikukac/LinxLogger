package com.example.linxlogger.wear

import android.content.Context
import android.content.SharedPreferences

/** The last message from the phone, in a small SharedPreferences file. Missing numbers are removed (= not available). */
object GlucoseStore {
    private const val FILE = "glucose"

    fun save(context: Context, d: WatchData, history: List<History.Point>) {
        val e = prefs(context).edit().clear()
            .putString("history", History.encode(history))
            .putString("text", d.text).putLong("time", d.timeMillis)
        d.mmol?.let { e.putFloat("mmol", it.toFloat()) }
        d.delta?.let { e.putFloat("delta", it.toFloat()) }
        d.tirPercent?.let { e.putInt("tir", it) }
        d.avgMmol?.let { e.putFloat("avg", it.toFloat()) }
        e.putInt("status", d.status)
        d.statusAtMillis?.let { e.putLong("status_at", it) }
        e.commit()  // not apply(): the listener's process may end right after
    }

    fun load(context: Context): WatchData {
        val p = prefs(context)
        fun dbl(key: String) = if (p.contains(key)) p.getFloat(key, 0f).toDouble().let { Math.round(it * 10) / 10.0 } else null
        return WatchData(
            p.getString("text", null), p.getLong("time", 0L),
            mmol = dbl("mmol"), delta = dbl("delta"),
            tirPercent = if (p.contains("tir")) p.getInt("tir", 0) else null,
            avgMmol = dbl("avg"),
            status = p.getInt("status", WatchStatus.OK),
            statusAtMillis = if (p.contains("status_at")) p.getLong("status_at", 0L) else null,
        )
    }

    fun history(context: Context): List<History.Point> = History.decode(prefs(context).getString("history", null))

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
