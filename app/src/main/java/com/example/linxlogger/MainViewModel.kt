package com.example.linxlogger

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val bleManager = BleManager(application)
    private val deviceStore = DeviceStore(application)
    private val scanner = DeviceScanner(application)

    val state: StateFlow<BleState> = bleManager.state
    val readings: StateFlow<List<GlucoseReading>> = bleManager.readings
    val log: StateFlow<List<String>> = bleManager.log
    val session: StateFlow<SessionInfo?> = bleManager.session

    /** The sensor we're using (persisted). */
    val device: StateFlow<CgmDevice?> =
        deviceStore.saved.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val candidates: StateFlow<List<DeviceCandidate>> = scanner.candidates
    val scanning: StateFlow<Boolean> = scanner.scanning

    private val _showPicker = MutableStateFlow(false)
    val showPicker: StateFlow<Boolean> = _showPicker

    private var autoStarted = false

    /**
     * Called once permissions are granted (on launch and from the Connect button).
     * Picks the sensor automatically when it can, otherwise opens the picker.
     */
    fun start() {
        viewModelScope.launch {
            val candidates = scanner.refreshBonded()
            val saved = deviceStore.current()
            val selection = DeviceSelection.choose(saved, candidates, BuildConfig.LINX_DEVICE_MAC)
            if (selection == null) {
                bleManager.note("No sensor selected — choose one")
                openPicker()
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
            bleManager.connect(device.mac)
        }
    }

    /** Auto-start once per ViewModel lifetime (not again on rotation). */
    fun autoStartOnce() {
        if (autoStarted) return
        autoStarted = true
        start()
    }

    fun connect() = start()
    fun disconnect() = bleManager.disconnect()
    fun refreshNow() { bleManager.refreshNow() }

    fun openPicker() {
        _showPicker.value = true
        scanner.startScan()
    }

    fun closePicker() {
        scanner.stopScan()
        _showPicker.value = false
    }

    fun rescan() = scanner.startScan()

    fun selectDevice(device: CgmDevice) {
        closePicker()
        // Re-picking the sensor we're already using: don't drop a working link.
        val sameDevice = device.mac.equals(this.device.value?.mac, ignoreCase = true)
        val active = state.value.let {
            it is BleState.Ready || it is BleState.Connecting || it is BleState.DiscoveringServices ||
                it is BleState.Connected || it is BleState.WaitingForSensor
        }
        if (sameDevice && active) return
        viewModelScope.launch {
            deviceStore.save(device)
            bleManager.note("Selected sensor ${device.label}")
            bleManager.connect(device.mac)
        }
    }

    fun onPermissionsDenied() =
        bleManager.reportError("Bluetooth permission denied — grant it in Settings › Apps › LinxLogger")

    override fun onCleared() {
        super.onCleared()
        scanner.stopScan()
        bleManager.disconnect()
    }
}
