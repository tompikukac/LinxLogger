package com.example.linxlogger.wear

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

/**
 * M20b-1: the watch app's only screen — asks once for the notification permission the phone's alarms need
 * (Wear OS 4+), then says whether alerts can show. Everything else happens in complications and the watch face.
 */
class MainActivity : Activity() {
    private lateinit var text: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        text = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            setPadding(36, 36, 36, 36)
        }
        setContentView(text)
        if (Build.VERSION.SDK_INT >= 33 && !AlertNotifier.canNotify(this)) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        update()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        update()
    }

    private fun update() {
        text.text = if (AlertNotifier.canNotify(this))
            "LinxLogger\n\nAlarms from the phone can show here ✓\n\nChoose them on the phone: Settings › Watch alerts."
        else
            "LinxLogger\n\nNotifications are off — phone alarms can't show on the watch.\n\nAllow them in the watch's Settings › Apps › LinxLogger."
    }
}
