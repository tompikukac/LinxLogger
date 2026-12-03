package com.example.linxlogger.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

sealed class BleState {
    object Disconnected : BleState()
    object Connecting : BleState()
    object Connected : BleState()
    object DiscoveringServices : BleState()
    object Ready : BleState()
    data class Error(val message: String) : BleState()
}

data class RawReading(
    val timestamp: Long = System.currentTimeMillis(),
    val bytes: ByteArray
) {
    val hex: String get() = bytes.joinToString(" ") { "%02X".format(it) }
    override fun equals(other: Any?) = other is RawReading && bytes.contentEquals(other.bytes)
    override fun hashCode() = bytes.contentHashCode()
}

@SuppressLint("MissingPermission")
class BleManager(private val context: Context) {

    private val tag = "BleManager"

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter = bluetoothManager.adapter

    private var gatt: BluetoothGatt? = null

    private val _state = MutableStateFlow<BleState>(BleState.Disconnected)
    val state: StateFlow<BleState> = _state

    private val _readings = MutableStateFlow<List<RawReading>>(emptyList())
    val readings: StateFlow<List<RawReading>> = _readings

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    fun connect(macAddress: String) {
        if (!bluetoothAdapter.isEnabled) {
            updateState(BleState.Error("Bluetooth is disabled"))
            return
        }
        addLog("Connecting to $macAddress …")
        updateState(BleState.Connecting)
        val device = bluetoothAdapter.getRemoteDevice(macAddress)
        gatt = device.connectGatt(context, true, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        addLog("Disconnecting…")
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        updateState(BleState.Disconnected)
    }

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    addLog("Connected — discovering services…")
                    updateState(BleState.DiscoveringServices)
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    addLog("Disconnected (status=$status)")
                    updateState(BleState.Disconnected)
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                updateState(BleState.Error("Service discovery failed: $status"))
                return
            }
            addLog("Services discovered")
            updateState(BleState.Connected)

            val service = gatt.getService(UUID.fromString(BleConstants.CGM_SERVICE))
            if (service == null) {
                updateState(BleState.Error("CGM service (0x181F) not found"))
                return
            }

            val characteristic = service.getCharacteristic(UUID.fromString(BleConstants.CGM_MEASUREMENT))
            if (characteristic == null) {
                updateState(BleState.Error("CGM Measurement (0x2AA7) not found"))
                return
            }

            enableNotifications(gatt, characteristic)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == UUID.fromString(BleConstants.CGM_MEASUREMENT)) {
                val reading = RawReading(bytes = value)
                addLog("Notification: ${reading.hex} (${value.size} bytes)")
                _readings.value = (_readings.value + reading).takeLast(100)
            }
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            onCharacteristicChanged(gatt, characteristic, characteristic.value ?: return)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                addLog("Notifications enabled ✓")
                updateState(BleState.Ready)
            } else {
                updateState(BleState.Error("Failed to enable notifications: $status"))
            }
        }
    }

    private fun enableNotifications(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic
    ) {
        gatt.setCharacteristicNotification(characteristic, true)

        val descriptor = characteristic.getDescriptor(UUID.fromString(BleConstants.CCCD_UUID))
        if (descriptor == null) {
            updateState(BleState.Error("CCCD descriptor not found on 0x2AA7"))
            return
        }

        addLog("Writing CCCD to enable notifications…")

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    private fun updateState(state: BleState) {
        Log.d(tag, "State → $state")
        _state.value = state
    }

    private fun addLog(message: String) {
        Log.d(tag, message)
        _log.value = (_log.value + message).takeLast(200)
    }
}