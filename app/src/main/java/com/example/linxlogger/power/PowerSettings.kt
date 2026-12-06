package com.example.linxlogger.power

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/** Reads the power status and opens the screens that fix it. */
object PowerSettings {

    private const val TAG = "PowerSettings"

    fun status(context: Context): PowerStatus {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return PowerStatus(
            vendor = Vendor.from(Build.MANUFACTURER),
            ignoringBatteryOptimizations = pm.isIgnoringBatteryOptimizations(context.packageName),
            backgroundRestricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && am.isBackgroundRestricted,
        )
    }

    fun open(context: Context, action: PowerAction) {
        when (action) {
            PowerAction.REQUEST_IGNORE_OPTIMIZATIONS -> requestIgnoreOptimizations(context)
            PowerAction.APP_DETAILS -> openAppDetails(context)
            PowerAction.VENDOR_AUTOSTART -> openVendorAutostart(context)
        }
    }

    /**
     * The direct "Allow?" dialog. Permitted for this app's use case (it must keep a
     * medical-device connection alive); falls back to the allowlist screen.
     */
    @SuppressLint("BatteryLife")
    private fun requestIgnoreOptimizations(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())
        if (!tryStart(context, direct)) tryStart(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    private fun openAppDetails(context: Context) {
        tryStart(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
    }

    /** Vendor screens move between OS versions — try the known ones, then fall back to App info. */
    private fun openVendorAutostart(context: Context) {
        val candidates = when (Vendor.from(Build.MANUFACTURER)) {
            Vendor.XIAOMI -> listOf(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            )
            Vendor.HUAWEI -> listOf(
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            )
            else -> emptyList()
        }
        for (c in candidates) if (tryStart(context, Intent().setComponent(c))) return
        openAppDetails(context)
    }

    private fun tryStart(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Log.d(TAG, "Not available: $intent")
        false
    } catch (e: SecurityException) {
        Log.d(TAG, "Not allowed: $intent")
        false
    }
}
