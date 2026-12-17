package com.example.linxlogger.watch

import android.content.Context
import android.util.Log
import com.example.linxlogger.SensorController
import com.example.linxlogger.alarm.WatchAlert
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * M20a (minimal): pushes the current glucose text to the LinxLogger watch app over the Wearable Data Layer.
 * - Only while a watch **with our app** (capability [CAPABILITY]) is reachable — otherwise nothing is sent.
 * - Sends every new reading and every change of what is shown ([WatchText.shouldSend]); urgent data item, ~50 bytes.
 * - A watch that (re)connects gets the current value at once.
 * Started with the foreground service, never stopped (the process ends with it). Main thread only.
 */
class WatchSync(context: Context, private val controller: () -> SensorController) : com.example.linxlogger.alarm.WatchAlertOut {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false
    private var watchReachable = false
    /** Reachable watches with our app (node ids), for the alert messages. */
    private var nodes: Set<String> = emptySet()
    private val _connected = MutableStateFlow(false)
    /** A watch with the LinxLogger watch app is reachable now (Settings › Watch alerts). */
    val connected: StateFlow<Boolean> = _connected
    private var current: WatchValue? = null
    private var lastSent: WatchValue? = null
    private var seenReading = false

    fun start() {
        if (started) return
        started = true
        try {
            val capabilities = Wearable.getCapabilityClient(app)
            capabilities.addListener({ info: CapabilityInfo -> onWatch(info.nodes.map { it.id }.toSet()) }, CAPABILITY)
            capabilities.getCapability(CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener { info -> onWatch(info.nodes.map { it.id }.toSet()) }
                .addOnFailureListener { Log.i(TAG, "No Wearable API (${it.message}) — watch sync idle") }
        } catch (e: Exception) {
            Log.i(TAG, "No Wearable API — watch sync idle", e)
            return
        }
        scope.launch {
            val c = controller()
            combine(c.state, c.readings, c.session, c.averages) { state, readings, session, averages ->
                WatchText.of(state, readings, session?.status?.isSevere == true, System.currentTimeMillis(),
                    averages.takeIf { it.computed }, session)
            }.collect { value ->
                // At process start the state begins as Disconnected: don't tell the watch "monitoring stopped" before
                // monitoring has even started — only after this process has seen it running.
                if (value != null && value.status != WatchStatus.STOPPED) seenReading = true
                else if (value != null && !seenReading) return@collect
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

    private fun onWatch(ids: Set<String>) {
        nodes = ids
        val reachable = ids.isNotEmpty()
        if (reachable == watchReachable) return
        watchReachable = reachable
        _connected.value = reachable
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
            dataMap.putInt(KEY_STATUS, value.status)
            value.statusAtMillis?.let { dataMap.putLong(KEY_STATUS_AT, it) }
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

    /**
     * M20b-1: show an alarm on the watch (the watch app posts its own notification and vibrates). A message, not a
     * data item: if no watch is reachable it is dropped — never delivered late. Returns false if no watch is reachable.
     */
    override fun sendAlert(alert: WatchAlert): Boolean {
        val map = DataMap().apply {
            putString(KEY_ALERT_TYPE, alert.type)
            putString(KEY_ALERT_TITLE, alert.title)
            putString(KEY_ALERT_TEXT, alert.text)
            putBoolean(KEY_ALERT_URGENT, alert.urgent)
            putLong(KEY_ALERT_TIME, alert.timeMillis)
            putInt(KEY_ALERT_SNOOZE, alert.snoozeMin)
        }
        return message(PATH_ALERT, map.toByteArray(), "alert ${alert.type}")
    }

    /** M20b-1: the alarm ended or was snoozed — remove it from the watch. */
    override fun clearAlert(type: String) {
        message(PATH_ALERT_CLEAR, type.toByteArray(), "clear $type")
    }

    private fun message(path: String, payload: ByteArray, what: String): Boolean {
        val targets = nodes
        if (targets.isEmpty()) return false
        for (node in targets) {
            try {
                Wearable.getMessageClient(app).sendMessage(node, path, payload)
                    .addOnSuccessListener { Log.d(TAG, "Watch $what sent") }
                    .addOnFailureListener { controller().note("Watch: $what not delivered (${it.message})") }
            } catch (e: Exception) {
                Log.w(TAG, "Watch $what failed", e)
                return false
            }
        }
        return true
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
        const val KEY_STATUS = "status"
        const val KEY_STATUS_AT = "status_at"
        const val KEY_HIST_TIME = "hist_t"
        const val KEY_HIST_MMOL = "hist_v"
        /** M20b-1 alerts (contract with the watch app's GlucoseListener / AlertActions). */
        const val PATH_ALERT = "/alert"
        const val PATH_ALERT_CLEAR = "/alert/clear"
        /** Watch → phone: Snooze pressed on the watch; payload = alarm type name. */
        const val PATH_ALERT_SNOOZE = "/alert/snooze"
        const val KEY_ALERT_TYPE = "type"
        const val KEY_ALERT_TITLE = "title"
        const val KEY_ALERT_TEXT = "text"
        const val KEY_ALERT_URGENT = "urgent"
        const val KEY_ALERT_TIME = "time"
        const val KEY_ALERT_SNOOZE = "snooze"
    }
}
