package com.example.linxlogger

import com.example.linxlogger.ble.GattOpQueue
import org.junit.Assert.assertEquals
import org.junit.Test

class GattOpQueueTest {
    private class FakeClient { val started = mutableListOf<String>() }

    private var client: FakeClient? = FakeClient()
    private val failed = mutableListOf<String>()
    private val queue = GattOpQueue({ client }, { failed += it })
    private fun op(name: String, ok: Boolean = true) = queue.enqueue(name) { it.started += name; ok }

    @Test fun oneAtATimeInOrder() {
        op("a"); op("b"); op("c")
        assertEquals(listOf("a"), client!!.started)
        queue.done()
        assertEquals(listOf("a", "b"), client!!.started)
        queue.done()
        assertEquals(listOf("a", "b", "c"), client!!.started)
    }

    @Test fun anOperationThatCannotStartIsSkipped() {
        op("a", ok = false); op("b")
        assertEquals(listOf("a", "b"), client!!.started)
        assertEquals(listOf("a"), failed)
    }

    @Test fun waitsWithoutAClient() {
        client = null
        op("a")
        assertEquals(1, queue.size)
        client = FakeClient()
        queue.done()   // e.g. the next callback
        assertEquals(listOf("a"), client!!.started)
    }

    @Test fun clearDropsPendingAndInFlight() {
        op("a"); op("b")
        queue.clear()
        assertEquals(0, queue.size)
        op("c")   // not blocked by the dropped in-flight "a"
        assertEquals(listOf("a", "c"), client!!.started)
    }
}
