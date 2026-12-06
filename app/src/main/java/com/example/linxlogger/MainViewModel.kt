package com.example.linxlogger

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.linxlogger.alarm.AlarmRule
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.alarm.AlarmType
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.device.DeviceCandidate
import com.example.linxlogger.service.GlucoseService
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.UploadConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Thin UI layer over the process-wide [SensorController] (which keeps running in
 * [GlucoseService] when the UI is gone). Only picker visibility lives here.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val controller = application.container.controller
    private val upload = application.container.upload
    private val alarms = application.container.alarms

    val state: StateFlow<BleState> = controller.state
    val readings: StateFlow<List<GlucoseReading>> = controller.readings
    val storedCount: StateFlow<Int> = controller.storedCount
    val averages: StateFlow<com.example.linxlogger.stats.GlucoseAverages> = controller.averages
    val variability: StateFlow<com.example.linxlogger.stats.VariabilityData> = controller.variability
    val agp: StateFlow<Map<Int, com.example.linxlogger.stats.AgpResult>?> = controller.agp
    val tir: StateFlow<Map<Int, com.example.linxlogger.stats.TirPeriod>?> = controller.tir
    val chartHistory: StateFlow<List<Pair<Long, Double>>> = controller.chartHistory
    val storage: StateFlow<StorageStats> = controller.storage
    val log: StateFlow<List<String>> = controller.log
    val session: StateFlow<SessionInfo?> = controller.session
    val device: StateFlow<CgmDevice?> = controller.device
    val candidates: StateFlow<List<DeviceCandidate>> = controller.candidates
    val scanning: StateFlow<Boolean> = controller.scanning
    val sync: StateFlow<SyncStatus> = upload.status

    fun saveUpload(config: UploadConfig) = viewModelScope.launch { upload.save(config) }
    fun disableUpload() = viewModelScope.launch { upload.disable() }
    suspend fun testConnection(config: UploadConfig) = upload.testConnection(config)
    fun uploadNow() = upload.uploadNow()

    val alarmSettings: StateFlow<AlarmSettings?> = alarms.settings
    fun setAlarmRule(type: AlarmType, rule: AlarmRule) = alarms.setRule(type, rule)
    fun testAlarm() = alarms.test()

    private val _showPicker = MutableStateFlow(false)
    val showPicker: StateFlow<Boolean> = _showPicker

    private var autoStarted = false

    /**
     * On launch (permissions granted): connect unless the user explicitly pressed
     * Disconnect last time. If the service is already running, this just attaches.
     */
    fun autoStartOnce() {
        if (autoStarted) return
        autoStarted = true
        // Already running (service started at boot, or app reopened from the notification):
        // just make sure the service is up — reconnecting would drop a working link.
        if (controller.isStarted) return GlucoseService.start(getApplication())
        viewModelScope.launch {
            if (controller.isMonitoringEnabled() != false) connect()
        }
    }

    /** Connect button / permissions just granted. */
    fun connect() {
        controller.start(onNeedsChoice = ::openPicker)
        GlucoseService.start(getApplication())
    }

    /** Disconnect button: stops monitoring and the background service. */
    fun disconnect() {
        controller.stop()
        GlucoseService.stop(getApplication())
    }

    fun refreshNow() = controller.refreshNow()

    fun openPicker() {
        _showPicker.value = true
        controller.startScan()
    }

    fun closePicker() {
        controller.stopScan()
        _showPicker.value = false
    }

    fun rescan() = controller.startScan()

    fun selectDevice(device: CgmDevice) {
        closePicker()
        if (controller.selectDevice(device)) GlucoseService.start(getApplication())
    }

    fun onPermissionsDenied() =
        controller.reportError("Bluetooth permission denied — grant it in Settings › Apps › LinxLogger")

    override fun onCleared() {
        super.onCleared()
        controller.stopScan()
        // The connection itself belongs to SensorController/GlucoseService and keeps running.
    }
}
