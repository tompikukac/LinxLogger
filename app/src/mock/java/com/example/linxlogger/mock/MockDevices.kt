package com.example.linxlogger.mock

import com.example.linxlogger.device.DeviceCandidate
import com.example.linxlogger.device.DeviceSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The sensor list of the mock build: only the simulated sensor, "paired" and connected while its link is up. */
class MockDevices(private val cgm: MockCgm) : DeviceSource {
    private val _candidates = MutableStateFlow<List<DeviceCandidate>>(emptyList())
    override val candidates: StateFlow<List<DeviceCandidate>> = _candidates
    override val scanning: StateFlow<Boolean> = MutableStateFlow(false)

    override fun refreshBonded(): List<DeviceCandidate> {
        val list = listOf(DeviceCandidate(cgm.device, bonded = true, connectedNow = cgm.linkUp(), rssi = -60, looksLikeCgm = true))
        _candidates.value = list
        return list
    }

    override fun startScan(durationMs: Long) { refreshBonded() }
    override fun stopScan() = Unit
}
