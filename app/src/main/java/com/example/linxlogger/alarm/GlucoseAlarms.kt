package com.example.linxlogger.alarm

import androidx.compose.ui.graphics.toArgb
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ui.rangeColor
import com.example.linxlogger.ui.theme.RangeStale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Process-wide alarm runner (built by [AppContainer], started/stopped with the foreground
 * service). Evaluates on every new stored reading, every 30 s (signal loss, snooze end)
 * and on each Doze-safe watchdog alarm (~5 min) when the CPU sleeps. Decisions come
 * from the pure [AlarmEvaluator]; this class only shows notifications and logs.
 * Alarm state is in memory: after a process restart a still-active alarm sounds again
 * (the safe direction).
 */
class GlucoseAlarms(
    private val store: AlarmSettingsStore,
    private val notifier: AlarmNotifier,
    /** Lazy: building the controller is not needed for e.g. a snooze in a fresh process until it logs. */
    controllerProvider: () -> com.example.linxlogger.SensorController,
    /** M20b-1: alarms switched to "also on the watch" go there. */
    watchProvider: () -> WatchAlertOut,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller by lazy(controllerProvider)
    private val watch by lazy(watchProvider)
    /** Alarms currently shown on the watch (cleared there when they end or are snoozed). */
    private val onWatch = mutableSetOf<AlarmType>()

    /** null until DataStore has answered — never evaluate with default settings by mistake. */
    val settings: StateFlow<AlarmSettings?> = store.settings.stateIn(scope, SharingStarted.Eagerly, null)

    private val _state = MutableStateFlow(AlarmState())
    val state: StateFlow<AlarmState> = _state

    private var job: Job? = null
    /** Last text shown per alarm (silent refresh only when it changed). */
    private val shown = mutableMapOf<AlarmType, String>()

    init {
        notifier.createChannels()
    }

    fun start() {
        if (job != null) return
        val ticker = flow { while (true) { emit(Unit); delay(TICK_MS) } }
        job = scope.launch {
            combine(controller.readings, controller.state, controller.session, settings, ticker) { _, _, _, _, _ -> }
                .collect { evaluateNow() }
        }
    }

    /** Monitoring stopped (Disconnect): no alarms, nothing left on screen. */
    fun stop() {
        job?.cancel()
        job = null
        _state.value = AlarmState()
        AlarmType.entries.forEach(notifier::cancel)
        shown.clear()
        onWatch.forEach { watch.clearAlert(it.name) }
        onWatch.clear()
    }

    fun evaluateNow() {
        if (job == null) return
        val settings = settings.value ?: return
        val now = System.currentTimeMillis()
        val readings = controller.readings.value
        val bleState = controller.state.value
        val input = AlarmInput(
            points = readings.map {
                AlarmPoint(it.epochMillis, it.record.timeOffsetMin, it.mmol, it.record.annunciation.isSevere)
            },
            nowMillis = now,
            sensorFault = controller.session.value?.status?.isSevere == true,
            // Not started: the readings shown are still the old sensor's — no signal-loss alarm.
            expectingData = bleState !is BleState.Disconnected && bleState !is BleState.SessionEnded &&
                bleState !is BleState.SensorNotStarted,
        )
        val result = AlarmEvaluator.evaluate(input, settings, _state.value)
        _state.value = result.state
        for (action in result.actions) {
            val type = action.type
            when (action) {
                is AlarmAction.Raise, is AlarmAction.Update -> {
                    val text = AlarmText.text(type, result.latest, result.trend, now)
                    val alert = action is AlarmAction.Raise
                    if (!alert && shown[type] == text) continue
                    val color = if (type == AlarmType.SIGNAL_LOSS || result.latest == null) RangeStale.toArgb()
                    else rangeColor(result.latest.mmol).toArgb()
                    if (notifier.show(type, text, color, settings[type].snoozeMin, alert)) shown[type] = text
                    if (action is AlarmAction.Raise) {
                        val toWatch = when {
                            !settings[type].sendsToWatch -> ""
                            sendToWatch(type, text, settings[type].snoozeMin, now) -> " (also on watch)"
                            else -> " (no watch connected)"
                        }
                        controller.note(if (action.repeat) "⚠ Alarm again: ${type.label} — $text$toWatch" else "⚠ Alarm: ${type.label} — $text$toWatch")
                    }
                }
                is AlarmAction.Clear -> {
                    notifier.cancel(type)
                    shown.remove(type)
                    clearOnWatch(type)
                    controller.note("Alarm cleared: ${type.label}")
                }
            }
        }
    }

    /** Snooze button, swiped-away notification or the full-screen alarm's button. */
    fun snooze(type: AlarmType) {
        val settings = settings.value ?: return
        if (type !in _state.value.active) { notifier.cancel(type); return }
        _state.value = AlarmEvaluator.snooze(_state.value, type, settings, System.currentTimeMillis())
        notifier.cancel(type)
        shown.remove(type)
        clearOnWatch(type)
        controller.note("Alarm snoozed: ${type.label} for ${settings[type].snoozeMin} min")
    }

    fun test(): Boolean = notifier.test().also { if (it) controller.note("Test alarm") }

    /** M20b-1: a test alert on the watch (no snooze button). False = no watch connected. */
    fun testWatch(): Boolean {
        val sent = watch.sendAlert(WatchAlert(WatchAlert.TEST, "LinxLogger · Test alert",
            "This is how an alarm shows on your watch.", urgent = false, timeMillis = System.currentTimeMillis(), snoozeMin = 0))
        controller.note(if (sent) "Test alert sent to the watch" else "Test alert: no watch connected")
        return sent
    }

    private fun sendToWatch(type: AlarmType, text: String, snoozeMin: Int, now: Long): Boolean {
        val sent = watch.sendAlert(WatchAlert(type.name, AlarmText.title(type), text,
            urgent = type == AlarmType.URGENT_LOW, timeMillis = now, snoozeMin = snoozeMin))
        if (sent) onWatch += type
        return sent
    }

    private fun clearOnWatch(type: AlarmType) {
        if (onWatch.remove(type)) watch.clearAlert(type.name)
    }

    fun setRule(type: AlarmType, rule: AlarmRule) {
        scope.launch { store.save(type, rule) }
    }

    fun canNotify() = notifier.canNotify()
    fun canUseFullScreen() = notifier.canUseFullScreen()

    private companion object {
        const val TICK_MS = 30_000L
    }
}
