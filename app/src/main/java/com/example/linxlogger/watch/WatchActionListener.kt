package com.example.linxlogger.watch

import com.example.linxlogger.alarm.AlarmType
import com.example.linxlogger.container
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** M20b-1: Snooze pressed on the watch ⇒ snooze the phone's alarm (which also clears it on the watch). */
class WatchActionListener : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WatchSync.PATH_ALERT_SNOOZE) return
        val name = String(event.data)
        val type = AlarmType.entries.firstOrNull { it.name == name } ?: return
        container.alarms.snooze(type)
    }
}
