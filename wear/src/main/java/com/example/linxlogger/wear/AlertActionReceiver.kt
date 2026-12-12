package com.example.linxlogger.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.TimeUnit

/** M20b-1: "Snooze" on a watch alert ⇒ message to the phone ("/alert/snooze", payload = type); the phone snoozes and clears it here. Non-exported. */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SNOOZE) return
        val type = intent.getStringExtra(EXTRA_TYPE) ?: return
        AlertNotifier.cancel(context, type)
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                val nodes = Tasks.await(Wearable.getNodeClient(app).connectedNodes, 10, TimeUnit.SECONDS)
                for (node in nodes) Tasks.await(Wearable.getMessageClient(app).sendMessage(node.id, PATH_SNOOZE, type.toByteArray()), 10, TimeUnit.SECONDS)
                Log.d(TAG, "Snooze $type sent to ${nodes.size} node(s)")
            } catch (e: Exception) {
                Log.w(TAG, "Snooze $type not delivered", e)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        private const val TAG = "AlertAction"
        const val ACTION_SNOOZE = "com.example.linxlogger.wear.SNOOZE"
        const val EXTRA_TYPE = "type"
        /** Contract with the phone (WatchSync.PATH_ALERT_SNOOZE / WatchActionListener). */
        const val PATH_SNOOZE = "/alert/snooze"
    }
}
