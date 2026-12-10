package com.example.linxlogger.flavor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.core.content.ContextCompat
import com.example.linxlogger.ble.BluetoothEnvironment
import com.example.linxlogger.ble.Scheduler
import com.example.linxlogger.ble.android.AndroidBluetoothEnvironment
import com.example.linxlogger.device.DeviceScanner
import com.example.linxlogger.device.DeviceSource
import com.example.linxlogger.ui.MeasurementStyle
import com.example.linxlogger.upload.UploadConfig

/**
 * The "real" build (M19): the Linx sensor through the phone's Bluetooth. Everything here is what
 * the app did before the flavors existed. The "mock" build has its own `Flavor` in `src/mock/`.
 */
object Flavor {
    const val IS_MOCK = false

    fun bluetooth(context: Context, scheduler: Scheduler, onNotificationBinder: (String) -> Unit): BluetoothEnvironment =
        AndroidBluetoothEnvironment(context, scheduler, onNotificationBinder = onNotificationBinder)

    fun devices(context: Context): DeviceSource = DeviceScanner(context)

    fun bluetoothPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.BLUETOOTH, Manifest.permission.ACCESS_FINE_LOCATION)
        }

    /** A connectedDevice foreground service without BLUETOOTH_CONNECT would throw on Android 14+. */
    fun hasServicePermission(context: Context): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            Manifest.permission.BLUETOOTH_CONNECT else Manifest.permission.BLUETOOTH
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    fun foregroundServiceType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0

    fun uploadConfig(entered: UploadConfig): UploadConfig = entered
}

/** No extra Settings rows in the real build. */
@Composable
fun FlavorSettingsRows(onOpen: () -> Unit) = Unit

@Composable
fun FlavorSettingsPage(measurement: MeasurementStyle, onBack: () -> Unit) = Unit
