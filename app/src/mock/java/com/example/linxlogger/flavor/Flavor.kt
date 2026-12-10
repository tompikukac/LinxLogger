package com.example.linxlogger.flavor

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import com.example.linxlogger.ble.BluetoothEnvironment
import com.example.linxlogger.ble.Scheduler
import com.example.linxlogger.device.DeviceSource
import com.example.linxlogger.mock.MockBluetoothEnvironment
import com.example.linxlogger.mock.MockDevices
import com.example.linxlogger.mock.MockRuntime
import com.example.linxlogger.upload.UploadConfig

/**
 * The "mock" build (M19): a simulated Linx sensor instead of Bluetooth, for repeatable tests on an
 * emulator. Installs next to the real app (own app id, database, settings). Never used for real data.
 */
object Flavor {
    const val IS_MOCK = true
    /** Uploads from the mock build always go to this user, never into a real user's series. */
    const val UPLOAD_USER = "mock"

    fun bluetooth(context: Context, scheduler: Scheduler, onNotificationBinder: (String) -> Unit): BluetoothEnvironment =
        MockBluetoothEnvironment(MockRuntime.cgm(context), scheduler, onNotificationBinder)

    fun devices(context: Context): DeviceSource = MockDevices(MockRuntime.cgm(context))

    /** No Bluetooth at all — runs on an emulator without it. */
    fun bluetoothPermissions(): Array<String> = emptyArray()

    fun hasServicePermission(context: Context): Boolean = true

    fun foregroundServiceType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0

    fun uploadConfig(entered: UploadConfig): UploadConfig = entered.copy(userName = UPLOAD_USER)
}
