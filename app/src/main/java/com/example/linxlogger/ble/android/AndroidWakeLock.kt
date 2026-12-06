package com.example.linxlogger.ble.android

import android.content.Context
import android.os.PowerManager
import com.example.linxlogger.ble.WakeLock

/** A non-reference-counted partial wake lock that is always acquired with a timeout. */
class AndroidWakeLock(context: Context, tag: String) : WakeLock {
    private val lock: PowerManager.WakeLock =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
            .apply { setReferenceCounted(false) }

    override fun acquire(maxMs: Long) = lock.acquire(maxMs)

    override fun release() {
        if (lock.isHeld) lock.release()
    }
}
