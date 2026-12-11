package com.example.linxlogger.watch

import android.content.Context
import android.util.Log
import com.example.linxlogger.SensorController
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * M20a (minimal): pushes the current glucose text to the LinxLogger watch app over the Wearable Data Layer.
 * - Only while a watch **with our app** (capability [CAPABILITY]) is reachable — otherwise nothing is sent.
 * - Sends when anything shown changes, plus a 10-min heartbeat ([WatchText.shouldSend]); urgent data item, ~50 bytes.
 * - A watch that (re)connects gets the current value at once.
 * Started with the foreground service, never stopped (the process ends with it). Main thread only.
 */
class WatchSync(context: Context, private val controller: () -> SensorController) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false
    private var watchReachable = false
    private var current: WatchValue? = null
    private var lastSent: WatchValue? = null
    private var seenReading = false

    fun start() {
        if (started) return
        started = true
        try {
            val capabilities = Wearable.getCapabilityClient(app)
            capabilities.addListener({ info: CapabilityInfo -> onWatch(info.nodes.isNotEmpty()) }, CAPABILITY)
            capabilities.getCapability(CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener { onWatch(it.nodes.isNotEmpty()) }
                .addOnFailureListener { Log.i(TAG, "No Wearable API (${it.message}) — watch sync idle") }
        } catch (e: Exception) {
            Log.i(TAG, "No Wearable API — watch sync idle", e)
            return
        }
        scope.launch {
            val c = controller()
            combine(c.state, c.readings, c.session, c.averages) { state, readings, session, averages ->
                WatchText.of(state, readings, session?.status?.isSevere == true, System.currentTimeMillis(),
                    averages.takeIf { it.computed })
            }.collect { value ->
                // At process start the state begins as Disconnected: don't flash "--" on the watch before monitoring
                // has even started — "--" only after this process has seen a reading.
                if (value?.text != WatchText.NO_DATA) seenReading = seenReading || value != null
                else if (!seenReading) return@collect
                current = value
                maybeSend()
            }
        }
    }

    /** Debug (adb): send [text] now, as a fresh reading, regardless of the rules. */
    fun sendTest(text: String) {
        val value = WatchValue(text, System.currentTimeMillis())
        put(value)
        controller().note("Watch: test value \"$text\" sent")
    }

    private fun onWatch(reachable: Boolean) {
        if (reachable == watchReachable) return
        watchReachable = reachable
        controller().note(if (reachable) "Watch connected — sending the current value" else "Watch not connected — watch sync paused")
        if (reachable) {
            lastSent = null  // the watch may hold anything: send the current value at once
            maybeSend()
        }
    }

    private fun maybeSend() {
        val value = current ?: return
        if (!watchReachable || !WatchText.shouldSend(lastSent, value)) return
        val withHistory = lastSent == null  // first message after (re)connecting: fill the watch's 3-h history
        lastSent = value
        put(value, withHistory)
    }

    private fun put(value: WatchValue, withHistory: Boolean = false) {
        val request = PutDataMapRequest.create(PATH).apply {
            dataMap.putString(KEY_TEXT, value.text)
            dataMap.putLong(KEY_TIME, value.timeMillis)
            value.mmol?.let { dataMap.putDouble(KEY_MMOL, it) }      // absent key = not available
            value.delta?.let { dataMap.putDouble(KEY_DELTA, it) }
            value.tirPercent?.let { dataMap.putInt(KEY_TIR, it) }
            value.avgMmol?.let { dataMap.putDouble(KEY_AVG, it) }
            if (withHistory && value.history.isNotEmpty()) {   // ~36 points ≈ 450 bytes, once per (re)connect
                dataMap.putLongArray(KEY_HIST_TIME, value.history.map { it.first }.toLongArray())
                dataMap.putFloatArray(KEY_HIST_MMOL, value.history.map { it.second.toFloat() }.toFloatArray())
            }
        }.asPutDataRequest().setUrgent()
        try {
            Wearable.getDataClient(app).putDataItem(request)
                .addOnSuccessListener { Log.d(TAG, "Sent \"${value.text}\"") }
                .addOnFailureListener {
                    Log.w(TAG, "Send failed: ${it.message}")
                    if (lastSent == value) lastSent = null  // retried with the next reading
                }
        } catch (e: Exception) {
            Log.w(TAG, "Send failed", e)
            if (lastSent == value) lastSent = null
        }
    }

    companion object {
        private const val TAG = "WatchSync"
        /** Declared by the watch app (wear/src/main/res/values/wear.xml). */
        const val CAPABILITY = "linxlogger_glucose"
        /** Shared contract with the watch app (GlucoseListener): path + keys. */
        const val PATH = "/glucose"
        const val KEY_TEXT = "text"
        const val KEY_TIME = "time"
        const val KEY_MMOL = "mmol"
        const val KEY_DELTA = "delta"
        const val KEY_TIR = "tir"
        const val KEY_AVG = "avg"
        const val KEY_HIST_TIME = "hist_t"
        const val KEY_HIST_MMOL = "hist_v"
    }
}
