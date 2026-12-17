package com.example.linxlogger.wear

import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/**
 * Woken by the system when the phone puts a new "/glucose" data item (phone: WatchSync): stores the text,
 * time and gauge numbers, asks the watch faces to refresh every LinxLogger complication, and is done. No service keeps running.
 */
class GlucoseListener : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        var changed = false
        for (event in events) {
            if (event.type != DataEvent.TYPE_CHANGED || event.dataItem.uri.path != PATH) continue
            val map = DataMapItem.fromDataItem(event.dataItem).dataMap
            val text = map.getString(KEY_TEXT) ?: continue
            fun dbl(key: String) = if (map.containsKey(key)) map.getDouble(key) else null
            val data = WatchData(
                text, map.getLong(KEY_TIME),
                mmol = dbl("mmol"), delta = dbl("delta"),
                tirPercent = if (map.containsKey("tir")) map.getInt("tir") else null,
                avgMmol = dbl("avg"),
                status = if (map.containsKey("status")) map.getInt("status") else WatchStatus.OK,
                statusAtMillis = if (map.containsKey("status_at")) map.getLong("status_at") else null,
            ).over(GlucoseStore.load(this))
            // 3-h history: the phone's points (sent once per reconnect) + this value, unless it's "--" or severe ("!").
            val sent = map.getLongArray("hist_t")?.zip(map.getFloatArray("hist_v")?.toList().orEmpty())
                ?.map { (t, v) -> History.Point(t, Math.round(v * 10) / 10.0) }.orEmpty()
            val current = data.mmol?.takeIf { data.hasReading && !text.endsWith("!") }?.let { History.Point(data.timeMillis, it) }
            GlucoseStore.save(this, data, History.merge(GlucoseStore.history(this), sent + listOfNotNull(current)))
            changed = true
        }
        if (changed) {
            GlucoseDataSource.requestUpdateAll(this)
            Log.d(TAG, "New value from the phone")
        }
    }

    /** M20b-1: an alarm from the phone ("/alert") or its end ("/alert/clear", payload = type). */
    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            PATH_ALERT -> {
                val m = try { DataMap.fromByteArray(event.data) } catch (e: Exception) { Log.w(TAG, "Bad alert", e); return }
                val type = m.getString("type") ?: return
                AlertNotifier.show(this, AlertNotifier.Alert(
                    type, m.getString("title") ?: "LinxLogger", m.getString("text") ?: "",
                    m.getBoolean("urgent"), m.getLong("time"), m.getInt("snooze"),
                ))
                Log.d(TAG, "Alert $type")
            }
            PATH_ALERT_CLEAR -> AlertNotifier.cancel(this, String(event.data))
        }
    }

    companion object {
        private const val TAG = "GlucoseListener"
        // Contract with the phone (WatchSync): path + keys (text, time, and optional mmol, delta, tir, avg).
        const val PATH = "/glucose"
        const val KEY_TEXT = "text"
        const val KEY_TIME = "time"
        // M20b-1 (WatchSync.PATH_ALERT…): keys type, title, text, urgent, time, snooze.
        const val PATH_ALERT = "/alert"
        const val PATH_ALERT_CLEAR = "/alert/clear"
    }
}
