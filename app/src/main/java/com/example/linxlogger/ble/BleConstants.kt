package com.example.linxlogger.ble

// CGM GATT UUIDs — standard Bluetooth SIG profile (see CLAUDE.md "Protocol Reference")
object BleConstants {

    // Service 0x181F = Continuous Glucose Monitoring
    const val CGM_SERVICE = "0000181f-0000-1000-8000-00805f9b34fb"

    // Characteristics
    const val CGM_MEASUREMENT      = "00002aa7-0000-1000-8000-00805f9b34fb" // NOTIFY (records arrive here after an RACP request)
    const val CGM_FEATURE          = "00002aa8-0000-1000-8000-00805f9b34fb" // READ
    const val CGM_STATUS           = "00002aa9-0000-1000-8000-00805f9b34fb" // READ
    const val CGM_SESSION_START    = "00002aaa-0000-1000-8000-00805f9b34fb" // READ/WRITE
    const val CGM_SESSION_RUN_TIME = "00002aab-0000-1000-8000-00805f9b34fb" // READ
    const val CGM_SPECIFIC_OPS_CP  = "00002aac-0000-1000-8000-00805f9b34fb" // WRITE/INDICATE — never write (would disturb the Linx app's session)
    const val RECORD_ACCESS_CP     = "00002a52-0000-1000-8000-00805f9b34fb" // WRITE/INDICATE

    // Descriptor
    const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

    // Device MAC — injected via BuildConfig from local.properties.
    // Never hardcode here. Use BuildConfig.LINX_DEVICE_MAC at runtime.
}
