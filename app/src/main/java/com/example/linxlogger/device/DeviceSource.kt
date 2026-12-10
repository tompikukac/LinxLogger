package com.example.linxlogger.device

import kotlinx.coroutines.flow.StateFlow

/**
 * Where sensor candidates come from: the phone's bonded/connected Bluetooth devices plus a short
 * scan ([DeviceScanner], real build) or the simulated sensor (mock build, M19).
 */
interface DeviceSource {
    val candidates: StateFlow<List<DeviceCandidate>>
    val scanning: StateFlow<Boolean>

    /** Bonded + currently-connected info only, no scan. Cheap; call before auto-selecting. */
    fun refreshBonded(): List<DeviceCandidate>
    fun startScan(durationMs: Long = 10_000L)
    fun stopScan()
}
