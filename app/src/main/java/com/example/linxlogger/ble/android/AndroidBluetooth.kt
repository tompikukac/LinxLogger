package com.example.linxlogger.ble.android

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.linxlogger.ble.BleConstants
import com.example.linxlogger.ble.BluetoothEnvironment
import com.example.linxlogger.ble.GattClient
import com.example.linxlogger.ble.GattEvents
import com.example.linxlogger.ble.GattOpQueue
import com.example.linxlogger.ble.Scheduler
import com.example.linxlogger.ble.short
import java.util.UUID

/** [BluetoothEnvironment] over Android's BluetoothManager and broadcasts. */
@SuppressLint("MissingPermission")
class AndroidBluetoothEnvironment(
    private val context: Context,
    private val scheduler: Scheduler,
    /**
     * Called on the binder thread when a notification arrives, before the hop to the
     * scheduler thread — so a wake lock can be taken before the CPU may sleep again.
     */
    private val onNotificationBinder: (uuid: String) -> Unit = {},
) : BluetoothEnvironment {

    private val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter = manager.adapter
    private var listener: BluetoothEnvironment.Listener? = null

    override val isEnabled: Boolean get() = adapter.isEnabled

    override fun isLinkUp(mac: String): Boolean =
        manager.getConnectedDevices(BluetoothProfile.GATT).any { it.address.equals(mac, ignoreCase = true) }

    override fun connect(mac: String, events: GattEvents): GattClient =
        AndroidGattClient(context, adapter.getRemoteDevice(mac), scheduler, events, onNotificationBinder)

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> listener?.onBluetoothOff()
                BluetoothAdapter.STATE_ON -> listener?.onBluetoothOn()
            }
        }
    }

    private val aclReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            device?.address?.let { listener?.onLinkUp(it) }
        }
    }

    private var registered = false

    override fun setListener(listener: BluetoothEnvironment.Listener?) {
        this.listener = listener
        if (listener != null && !registered) {
            // Broadcasts arrive on the main thread = the scheduler thread.
            ContextCompat.registerReceiver(
                context, stateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            // EXPORTED on purpose: ACL_CONNECTED is sent by the Bluetooth process (uid 1002), not by
            // system_server, and Android doesn't deliver it to NOT_EXPORTED receivers — ours never
            // got it from 2026-12-04 to 2026-12-21 (rejoins only via the backoff fallback). It's a
            // protected broadcast, so no app can fake it.
            ContextCompat.registerReceiver(
                context, aclReceiver, IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED),
                ContextCompat.RECEIVER_EXPORTED
            )
            registered = true
        }
    }

    override fun release() {
        listener = null
        if (!registered) return
        try {
            context.unregisterReceiver(stateReceiver)
            context.unregisterReceiver(aclReceiver)
        } catch (_: IllegalArgumentException) { /* not registered */ }
        registered = false
    }
}

/** [GattClient] over BluetoothGatt: queued operations, callbacks hopped to the scheduler thread. */
@SuppressLint("MissingPermission")
private class AndroidGattClient(
    context: Context,
    device: BluetoothDevice,
    private val scheduler: Scheduler,
    private val events: GattEvents,
    private val onNotificationBinder: (String) -> Unit,
) : GattClient {

    @Volatile private var gatt: BluetoothGatt? = null
    private val ops = GattOpQueue<BluetoothGatt>({ gatt }, { name -> post { events.onCannotStart(this, name) } })

    private fun post(block: () -> Unit) = scheduler.post { block() }
    private fun toUuid(s: String) = UUID.fromString(s)
    private fun service() = gatt?.getService(toUuid(BleConstants.CGM_SERVICE))
    private fun char(s: String) = service()?.getCharacteristic(toUuid(s))
    private fun key(c: BluetoothGattCharacteristic) = c.uuid.toString()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> post { events.onConnected(this@AndroidGattClient) }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    ops.clear()
                    post { events.onDisconnected(this@AndroidGattClient, status) }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            post { events.onServicesDiscovered(this@AndroidGattClient, status == BluetoothGatt.GATT_SUCCESS, status) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val k = key(c)
            val v = value.copyOf()
            onNotificationBinder(k)
            post { events.onChanged(this@AndroidGattClient, k, v) }
        }

        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            onCharacteristicChanged(g, c, c.value ?: return)
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            val k = key(c)
            val v = if (status == BluetoothGatt.GATT_SUCCESS) value.copyOf() else null
            post { events.onRead(this@AndroidGattClient, k, v, status) }
            ops.done()
        }

        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            onCharacteristicRead(g, c, c.value ?: ByteArray(0), status)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            val k = key(c)
            post { events.onWrite(this@AndroidGattClient, k, status == BluetoothGatt.GATT_SUCCESS, status) }
            ops.done()
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            val k = key(d.characteristic)
            post { events.onNotificationsEnabled(this@AndroidGattClient, k, status == BluetoothGatt.GATT_SUCCESS, status) }
            ops.done()
        }
    }

    init {
        // Direct connect onto the existing link — never a pending background connect.
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    override fun discoverServices() = gatt?.discoverServices() ?: false
    override fun hasService() = service() != null
    override fun hasCharacteristic(uuid: String) = char(uuid) != null

    override fun read(uuid: String) {
        val c = char(uuid) ?: return
        ops.enqueue("read ${c.uuid.short()}") { it.readCharacteristic(c) }
    }

    override fun write(uuid: String, value: ByteArray, label: String) {
        val c = char(uuid) ?: return
        ops.enqueue(label) { g ->
            val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, value, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = value
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }
    }

    override fun enableNotifications(uuid: String) {
        val c = char(uuid) ?: return
        val descriptor = c.getDescriptor(toUuid(BleConstants.CCCD_UUID)) ?: run {
            post { events.onNotificationsEnabled(this, uuid, false, -1) }
            return
        }
        val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0)
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        else
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        ops.enqueue("CCCD ${c.uuid.short()}") { g ->
            g.setCharacteristicNotification(c, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(descriptor)
            }
        }
    }

    override fun listenLocally(uuid: String) {
        val c = char(uuid) ?: return
        gatt?.setCharacteristicNotification(c, true)
    }

    override fun afterPending(action: () -> Unit) {
        ops.enqueue("after pending") {
            post(action)
            ops.done()
            true
        }
    }

    override fun disconnect() { gatt?.disconnect() }

    override fun close() {
        ops.clear()
        gatt?.close()
        gatt = null
    }
}
