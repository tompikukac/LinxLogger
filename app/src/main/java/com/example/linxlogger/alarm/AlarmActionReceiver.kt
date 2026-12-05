package com.example.linxlogger.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.linxlogger.LinxApp

/** Snooze button / notification swiped away (both = snooze). Non-exported. */
class AlarmActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val type = intent.getStringExtra(EXTRA_TYPE)
            ?.let { name -> AlarmType.entries.firstOrNull { it.name == name } } ?: return
        if (intent.action == ACTION_SNOOZE || intent.action == ACTION_DISMISSED) {
            (context.applicationContext as LinxApp).alarms.snooze(type)
        }
    }

    companion object {
        const val ACTION_SNOOZE = "com.example.linxlogger.alarm.SNOOZE"
        const val ACTION_DISMISSED = "com.example.linxlogger.alarm.DISMISSED"
        const val EXTRA_TYPE = "type"
    }
}
