package com.example.linxlogger.ble

/*
 * The Android pieces the CGM logic needs, as interfaces (M14) — so [CgmConnection] and
 * [CgmPoller] can be unit-tested with fakes (T4). Android implementations: `ble/android/`.
 *
 * Threading: the logic is single-threaded. Implementations deliver every callback through
 * the [Scheduler]'s thread (the main thread on Android).
 */

/** Timers and the clock. On Android: a main-thread Handler + System.currentTimeMillis(). */
interface Scheduler {
    fun now(): Long
    fun post(task: Runnable)
    fun postDelayed(task: Runnable, delayMs: Long)
    fun cancel(task: Runnable)
}

/** A partial wake lock, always acquired with a timeout. Thread-safe. */
interface WakeLock {
    fun acquire(maxMs: Long)
    fun release()
}

/** Phone Bluetooth: adapter state, the sensor link, and opening a GATT client. */
interface BluetoothEnvironment {
    val isEnabled: Boolean

    /** True while the phone has a link to [mac] (normally made by the Linx app). */
    fun isLinkUp(mac: String): Boolean

    /**
     * Join the existing link to [mac] with a new GATT client (direct connect,
     * autoConnect = false — never a pending background connect; see "join only").
     */
    fun connect(mac: String, events: GattEvents): GattClient

    /** Adapter on/off and "a link to some device came up" events. */
    fun setListener(listener: Listener?)

    /** Stop delivering events (unregister receivers). */
    fun release()

    interface Listener {
        fun onBluetoothOff()
        fun onBluetoothOn()
        /** A link to [mac] came up (ACL connected) — on Android, made by the Linx app. */
        fun onLinkUp(mac: String)
    }
}

/**
 * One GATT client. Requests are queued (one outstanding operation at a time); results come
 * back through [GattEvents]. Characteristics are addressed by UUID string ([BleConstants]),
 * all in the CGM service.
 */
interface GattClient {
    fun discoverServices(): Boolean
    /** True once services are discovered and the CGM service is there. */
    fun hasService(): Boolean
    fun hasCharacteristic(uuid: String): Boolean
    fun read(uuid: String)
    fun write(uuid: String, value: ByteArray, label: String)
    /** Write the CCCD: indications if supported (RACP), otherwise notifications. */
    fun enableNotifications(uuid: String)
    /** Local-only registration (no CCCD write) — for the Linx app's F003 tick. */
    fun listenLocally(uuid: String)
    /** Run [action] once every request queued so far has finished. */
    fun afterPending(action: () -> Unit)
    fun disconnect()
    /** Release the client; no more events. */
    fun close()
}

/** Callbacks of one [GattClient], delivered on the scheduler thread. */
interface GattEvents {
    fun onConnected(client: GattClient)
    fun onDisconnected(client: GattClient, status: Int)
    fun onServicesDiscovered(client: GattClient, success: Boolean, status: Int)
    fun onRead(client: GattClient, uuid: String, value: ByteArray?, status: Int)
    fun onWrite(client: GattClient, uuid: String, success: Boolean, status: Int)
    fun onNotificationsEnabled(client: GattClient, uuid: String, success: Boolean, status: Int)
    fun onChanged(client: GattClient, uuid: String, value: ByteArray)
    /** A request couldn't even be started. */
    fun onCannotStart(client: GattClient, name: String)
}
