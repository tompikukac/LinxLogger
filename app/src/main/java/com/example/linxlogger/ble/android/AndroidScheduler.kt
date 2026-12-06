package com.example.linxlogger.ble.android

import android.os.Handler
import android.os.Looper
import com.example.linxlogger.ble.Scheduler

/** [Scheduler] on the main thread. Note: Handler timers don't advance in deep sleep. */
class AndroidScheduler : Scheduler {
    private val handler = Handler(Looper.getMainLooper())
    override fun now() = System.currentTimeMillis()
    override fun post(task: Runnable) { handler.post(task) }
    override fun postDelayed(task: Runnable, delayMs: Long) { handler.postDelayed(task, delayMs) }
    override fun cancel(task: Runnable) = handler.removeCallbacks(task)
}
