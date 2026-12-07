package com.example.linxlogger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.linxlogger.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Restarts monitoring after a reboot or an app update — but only if the user had it
 * on (didn't press Disconnect). Both broadcasts are exempt from the background
 * foreground-service start restrictions, and connectedDevice is allowed from
 * BOOT_COMPLETED on Android 15. Not while paused (M17: no sensor for days).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.container
        CoroutineScope(Dispatchers.Main).launch {
            try {
                if (app.controller.shouldRunInBackground()) {
                    Log.i("BootReceiver", "${intent.action} — restarting monitoring")
                    GlucoseService.start(context)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
