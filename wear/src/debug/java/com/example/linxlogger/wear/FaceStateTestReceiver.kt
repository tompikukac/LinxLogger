package com.example.linxlogger.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Debug only: shows an old / missing-value state on the face at once (the next message from the phone replaces it).
 * `adb shell am broadcast -a com.example.linxlogger.wear.FACE_STATE -n com.example.linxlogger/com.example.linxlogger.wear.FaceStateTestReceiver
 *  --ei age <minutes since the reading> --ei status <WatchStatus code> [--ei at <minutes from now for status time>]`
 * — status 6/7 (new sensor) come without a reading, like the phone's. `--ef mmol <value> --ef delta <change>` fake the
 * glucose value / 15-min change (colour bands, pointer). No extras = just refresh the complications.
 */
class FaceStateTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.hasExtra("mmol") || intent.hasExtra("delta")) {
            val d = GlucoseStore.load(context)
            val mmol = if (intent.hasExtra("mmol")) intent.getFloatExtra("mmol", 0f).toDouble() else d.mmol
            val fake = d.copy(text = mmol?.let { WatchData.oneDecimal(it) + "→" } ?: d.text, mmol = mmol,
                delta = if (intent.hasExtra("delta")) intent.getFloatExtra("delta", 0f).toDouble() else d.delta)
            GlucoseStore.save(context, fake, GlucoseStore.history(context))
            Log.i("FaceStateTest", "Fake value: $fake")
        }
        if (intent.hasExtra("age") || intent.hasExtra("status")) {
            val now = System.currentTimeMillis()
            val d = GlucoseStore.load(context)
            val status = intent.getIntExtra("status", d.status)
            val at = if (intent.hasExtra("at")) now + intent.getIntExtra("at", 0) * 60_000L else null
            val newSensor = status == WatchStatus.WARMING_UP || status == WatchStatus.NOT_STARTED
            val time = if (intent.hasExtra("age")) now - intent.getIntExtra("age", 0) * 60_000L else d.timeMillis
            // like the phone: a new sensor's message has no reading — merged the same way as GlucoseListener does
            val fake = if (newSensor) WatchData(WatchData.NO_DATA, 0, status = status, statusAtMillis = at).over(d)
                       else d.copy(timeMillis = time, status = status, statusAtMillis = at)
            GlucoseStore.save(context, fake, GlucoseStore.history(context))
            Log.i("FaceStateTest", "Fake state: $fake")
        }
        GlucoseDataSource.requestUpdateAll(context)
    }
}
