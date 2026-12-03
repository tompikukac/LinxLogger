package com.example.linxlogger

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.linxlogger.BuildConfig
import com.example.linxlogger.ble.BleManager
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import kotlinx.coroutines.flow.StateFlow

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val bleManager = BleManager(application)

    val state: StateFlow<BleState> = bleManager.state
    val readings: StateFlow<List<GlucoseReading>> = bleManager.readings
    val log: StateFlow<List<String>> = bleManager.log
    val session: StateFlow<SessionInfo?> = bleManager.session

    // MAC comes from BuildConfig, which reads local.properties at build time
    private val deviceMac = BuildConfig.LINX_DEVICE_MAC

    fun connect() = bleManager.connect(deviceMac)
    fun disconnect() = bleManager.disconnect()
    fun refreshNow() { bleManager.refreshNow() }
    fun onPermissionsDenied() =
        bleManager.reportError("Bluetooth permission denied — grant it in Settings › Apps › LinxLogger")

    override fun onCleared() {
        super.onCleared()
        bleManager.disconnect()
    }
}