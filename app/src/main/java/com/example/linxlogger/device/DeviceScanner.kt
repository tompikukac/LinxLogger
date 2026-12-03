package com.example.linxlogger.device

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import com.example.linxlogger.ble.BleConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Finds Linx sensors from two sources:
 *  1. **Bonded devices** — the reliable source. The CGM only accepts bonded
 *     clients, and while the Linx app is connected the sensor may not
 *     advertise at all, so a scan alone could miss it.
 *  2. **A short BLE scan** — adds devices advertising the CGM service (0x181F)
 *     or a "LinX…" name, e.g. a new sensor not paired yet.
 *
 * Never pairs/bonds — pairing is the Linx app's job.
 */
@SuppressLint("MissingPermission")
class DeviceScanner(context: Context) {

    private val tag = "DeviceScanner"
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter = bluetoothManager.adapter
    private val handler = Handler(Looper.getMainLooper())
    private val cgmServiceUuid = ParcelUuid.fromString(BleConstants.CGM_SERVICE)

    private val _candidates = MutableStateFlow<List<DeviceCandidate>>(emptyList())
    val candidates: StateFlow<List<DeviceCandidate>> = _candidates

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning

    /** Seen during the current scan: mac → (rssi, advertises CGM service, name). */
    private val seen = mutableMapOf<String, Triple<Int, Boolean, String?>>()

    private val stopRunnable = Runnable { stopScan() }

    /** Bonded + currently-connected info only, no scan. Cheap; call before auto-selecting. */
    fun refreshBonded(): List<DeviceCandidate> {
        if (!adapter.isEnabled) return emptyList<DeviceCandidate>().also { _candidates.value = it }
        val connected = bluetoothManager.getConnectedDevices(BluetoothProfile.GATT).map { it.address }.toSet()
        val bonded = adapter.bondedDevices
            .filter { it.type == BluetoothDevice.DEVICE_TYPE_LE || it.type == BluetoothDevice.DEVICE_TYPE_DUAL }
            .map { d ->
                val s = seen[d.address]
                DeviceCandidate(
                    device = CgmDevice(d.address, d.name ?: s?.third),
                    bonded = true,
                    connectedNow = d.address in connected,
                    rssi = s?.first,
                    looksLikeCgm = DeviceSelection.isLinxName(d.name) || s?.second == true,
                )
            }
        val bondedMacs = bonded.map { it.device.mac }.toSet()
        val unbondedSeen = seen.filterKeys { it !in bondedMacs }
            .filter { (_, v) -> v.second || DeviceSelection.isLinxName(v.third) }
            .map { (mac, v) ->
                DeviceCandidate(CgmDevice(mac, v.third), bonded = false, connectedNow = false, rssi = v.first, looksLikeCgm = true)
            }
        val all = (bonded + unbondedSeen).sortedWith(
            compareByDescending<DeviceCandidate> { it.looksLikeCgm }
                .thenByDescending { it.bonded }
                .thenByDescending { it.connectedNow }
                .thenBy { it.device.label }
        )
        _candidates.value = all
        return all
    }

    fun startScan(durationMs: Long = SCAN_DURATION_MS) {
        val scanner = adapter.bluetoothLeScanner ?: return Unit.also { refreshBonded() }
        if (_scanning.value) return
        seen.clear()
        refreshBonded()
        // Unfiltered scan, matched in the callback: the sensor's advertisement may carry
        // the CGM service UUID, the "LinX" name, or both — a ScanFilter can't express "either".
        // Fine for a 10 s foreground scan.
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(null, settings, callback)
            _scanning.value = true
            handler.postDelayed(stopRunnable, durationMs)
        } catch (e: SecurityException) {
            Log.w(tag, "Scan not permitted", e)
        }
    }

    fun stopScan() {
        handler.removeCallbacks(stopRunnable)
        if (!_scanning.value) return
        try {
            adapter.bluetoothLeScanner?.stopScan(callback)
        } catch (e: SecurityException) {
            Log.w(tag, "stopScan not permitted", e)
        }
        _scanning.value = false
        refreshBonded()
    }

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name
            val hasCgm = result.scanRecord?.serviceUuids?.contains(cgmServiceUuid) == true
            if (!hasCgm && !DeviceSelection.isLinxName(name) && result.device.bondState != BluetoothDevice.BOND_BONDED) return
            val isNew = result.device.address !in seen
            seen[result.device.address] = Triple(result.rssi, hasCgm, name)
            if (isNew) {
                Log.d(tag, "Found ${name ?: "?"} rssi=${result.rssi} cgmService=$hasCgm")
                refreshBonded()
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(tag, "Scan failed: $errorCode")
            _scanning.value = false
        }
    }

    private companion object {
        const val SCAN_DURATION_MS = 10_000L
    }
}
