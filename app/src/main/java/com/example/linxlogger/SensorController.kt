package com.example.linxlogger

import android.content.Context
import com.example.linxlogger.ble.BleManager
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.device.DeviceCandidate
import com.example.linxlogger.device.DeviceScanner
import com.example.linxlogger.device.DeviceSelection
import com.example.linxlogger.device.DeviceStore
import com.example.linxlogger.device.SelectionReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Process-wide owner of the sensor connection. Lives in [LinxApp] so it outlives
 * activities; [GlucoseService] keeps the process alive in the background.
 * Everything runs on the main thread.
 */
class SensorController(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val bleManager = BleManager(appContext)
    private val deviceStore = DeviceStore(appContext)
    private val scanner = DeviceScanner(appContext)

    val state: StateFlow<BleState> = bleManager.state
    val readings: StateFlow<List<GlucoseReading>> = bleManager.readings
    val log: StateFlow<List<String>> = bleManager.log
    val session: StateFlow<SessionInfo?> = bleManager.session

    /** The sensor we're using (persisted). */
    val device: StateFlow<CgmDevice?> = deviceStore.saved.stateIn(scope, SharingStarted.Eagerly, null)

    val candidates: StateFlow<List<DeviceCandidate>> = scanner.candidates
    val scanning: StateFlow<Boolean> = scanner.scanning

    /** True once [start] has run in this process (so the service/activity don't double-start). */
    var isStarted = false
        private set

    init {
        // Persist the session end so a finished sensor is recognised after a restart.
        scope.launch {
            session.mapNotNull { it?.endsAtMillis }.distinctUntilChanged().collect { end ->
                device.value?.let { deviceStore.saveSessionEnd(it.mac, end) }
            }
        }
        // While the sensor is gone (session over or out of reach), watch for the Linx app
        // connecting a different LinX sensor — i.e. the user changed sensors — and follow it.
        scope.launch {
            while (true) {
                delay(SENSOR_CHANGE_CHECK_MS)
                val st = state.value
                if (st is BleState.SessionEnded || st is BleState.WaitingForSensor) checkForSensorChange()
            }
        }
    }

    /** Whether the user wants monitoring on (survives restarts; read by the boot receiver). */
    suspend fun isMonitoringEnabled() = deviceStore.monitoringEnabled()

    /** Start monitoring once per process. Safe to call from the service and the activity. */
    fun ensureStarted() {
        if (isStarted) return
        start()
    }

    /**
     * Pick the sensor automatically when possible and connect, otherwise report that
     * the user has to choose (UI opens the picker on [needsSensorChoice]).
     */
    fun start(onNeedsChoice: () -> Unit = {}) {
        isStarted = true
        scope.launch {
            deviceStore.setMonitoringEnabled(true)
            val candidates = scanner.refreshBonded()
            val saved = deviceStore.current()
            val selection = DeviceSelection.choose(saved, candidates, BuildConfig.LINX_DEVICE_MAC)
            if (selection == null) {
                bleManager.note("No sensor selected — choose one")
                onNeedsChoice()
                return@launch
            }
            // Fill in the name if we only knew the MAC (e.g. saved from the BuildConfig fallback)
            val device = candidates.firstOrNull { it.device.mac.equals(selection.device.mac, true) }
                ?.device ?: selection.device
            bleManager.note(
                when (selection.reason) {
                    SelectionReason.SENSOR_CHANGED -> "New sensor detected: ${device.label} (was ${saved?.label})"
                    SelectionReason.SAVED -> "Using saved sensor ${device.label}"
                    SelectionReason.ONLY_CONNECTED_CGM -> "Found sensor ${device.label} (connected to Linx app)"
                    SelectionReason.ONLY_BONDED_CGM -> "Found paired sensor ${device.label}"
                    SelectionReason.BUILD_CONFIG_FALLBACK -> "Using MAC from local.properties"
                }
            )
            if (device != saved) deviceStore.save(device)

            // Known-finished sensor (end time persisted earlier): don't connect, wait for a new one.
            val end = deviceStore.sessionEnd()
            if (selection.reason == SelectionReason.SAVED && end != null && System.currentTimeMillis() >= end) {
                bleManager.showSessionEnded(device.mac, end)
                return@launch
            }
            bleManager.connect(device.mac)
        }
    }

    /** User pressed Disconnect: stop monitoring until they connect again (also across reboots). */
    fun stop() {
        isStarted = false
        bleManager.disconnect()
        scope.launch { deviceStore.setMonitoringEnabled(false) }
    }

    fun refreshNow() = bleManager.refreshNow()

    /** Doze-safe watchdog alarm fired (see WatchdogAlarm). */
    fun onWatchdog() = bleManager.onWatchdog()

    fun startScan() = scanner.startScan()
    fun stopScan() = scanner.stopScan()

    /** Returns false if it's the sensor we're already actively using (nothing to do). */
    fun selectDevice(device: CgmDevice): Boolean {
        val sameDevice = device.mac.equals(this.device.value?.mac, ignoreCase = true)
        val active = state.value.let {
            it is BleState.Ready || it is BleState.Connecting || it is BleState.DiscoveringServices ||
                it is BleState.Connected || it is BleState.WaitingForSensor || it is BleState.BluetoothOff
        }
        if (sameDevice && active) return false
        isStarted = true
        scope.launch {
            deviceStore.setMonitoringEnabled(true)
            deviceStore.save(device)
            bleManager.note("Selected sensor ${device.label}")
            bleManager.connect(device.mac)
        }
        return true
    }

    fun reportError(message: String) = bleManager.reportError(message)
    fun note(message: String) = bleManager.note(message)

    private suspend fun checkForSensorChange() {
        val saved = deviceStore.current() ?: return
        val selection = DeviceSelection.choose(saved, scanner.refreshBonded(), fallbackMac = null)
        if (selection?.reason != SelectionReason.SENSOR_CHANGED) return
        bleManager.note("New sensor detected: ${selection.device.label} (was ${saved.label})")
        deviceStore.save(selection.device)
        bleManager.connect(selection.device.mac)
    }

    private companion object {
        const val SENSOR_CHANGE_CHECK_MS = 30_000L
    }
}
