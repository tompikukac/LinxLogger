package com.example.linxlogger.ble

import java.util.UUID

/** "0A A0 52 00" — for logs. */
internal fun ByteArray.toHex() = joinToString(" ") { "%02X".format(it) }

/** Short name like "2AA7" for SIG-base UUIDs, full UUID otherwise. */
internal fun UUID.short(): String {
    val s = toString()
    return if (s.endsWith("-0000-1000-8000-00805f9b34fb")) s.substring(4, 8).uppercase() else s
}
