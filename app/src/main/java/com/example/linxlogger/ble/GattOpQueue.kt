package com.example.linxlogger.ble

/**
 * Android allows only one outstanding GATT operation per client, so every read/write is
 * queued and the next one starts when the previous one's callback calls [done].
 * Generic over the client type so it can be unit-tested without Android.
 *
 * Thread-safe: callbacks arrive on binder threads, requests come from the main thread.
 */
class GattOpQueue<G : Any>(
    /** The client to run operations on; null = not connected (operations wait). */
    private val client: () -> G?,
    /** Told when an operation could not even be started. */
    private val onCannotStart: (name: String) -> Unit,
) {
    private val queue = ArrayDeque<Pair<String, (G) -> Boolean>>()
    private var inFlight = false

    /** Queue [op]; it returns false if it couldn't be started (then the next one runs). */
    fun enqueue(name: String, op: (G) -> Boolean) {
        synchronized(queue) { queue.addLast(name to op) }
        runNext()
    }

    /** The running operation finished (its GATT callback fired). */
    fun done() {
        synchronized(queue) { inFlight = false }
        runNext()
    }

    /** Drop everything (link lost / closed). */
    fun clear() = synchronized(queue) {
        queue.clear()
        inFlight = false
    }

    val size: Int get() = synchronized(queue) { queue.size }

    private fun runNext() {
        val c = client() ?: return
        val next = synchronized(queue) {
            if (inFlight) return
            queue.removeFirstOrNull()?.also { inFlight = true }
        } ?: return
        val (name, op) = next
        if (!op(c)) {
            onCannotStart(name)
            done()
        }
    }
}
