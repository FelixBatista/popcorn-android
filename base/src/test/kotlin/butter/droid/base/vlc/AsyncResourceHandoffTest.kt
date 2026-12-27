// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Test

class AsyncResourceHandoffTest {
    private class Queue : Executor {
        private val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { tasks.add(command) }
        fun next() { tasks.removeFirst().run() }
        fun drain() { while (tasks.isNotEmpty()) next() }
        fun size() = tasks.size
    }

    private val worker = Queue()
    private val delivery = Queue()
    private val disposed = mutableListOf<String>()
    private val handoff = AsyncResourceHandoff<String, String>(worker, delivery, disposed::add)

    @Test fun preparedResourceIsTransferredExactlyOnce() {
        val ticket = handoff.prepare("source") { "warm" }
        worker.drain()
        assertTrue(handoff.handoff(ticket))
        val results = mutableListOf<String?>()
        handoff.claim("source", { "fresh" }, results::add)
        handoff.expireIfUnclaimed(ticket)
        handoff.claim("source", { "second" }, results::add)
        worker.drain()
        delivery.drain()
        assertEquals(listOf("warm", "second"), results)
        assertTrue(disposed.isEmpty())
    }

    @Test fun playerCanClaimWhilePreparationIsStillRunning() {
        val ticket = handoff.prepare("source") { "warm" }
        handoff.handoff(ticket)
        val results = mutableListOf<String?>()
        handoff.claim("source", { fail("Unexpected second creation"); "fresh" }, results::add)
        assertEquals(0, delivery.size())
        worker.drain()
        delivery.drain()
        assertEquals(listOf("warm"), results)
    }

    @Test fun mismatchedSourceDoesNotTakePreparedResource() {
        val ticket = handoff.prepare("first") { "first-resource" }
        handoff.handoff(ticket)
        val results = mutableListOf<String?>()
        handoff.claim("second", { "second-resource" }, results::add)
        worker.drain()
        delivery.drain()
        handoff.expireIfUnclaimed(ticket)
        worker.drain()
        assertEquals(listOf("second-resource"), results)
        assertEquals(listOf("first-resource"), disposed)
    }

    @Test fun cancellationBeforeWorkSkipsCreation() {
        var created = false
        val ticket = handoff.prepare("source") { created = true; "resource" }
        handoff.cancel(ticket)
        worker.drain()
        assertFalse(created)
        assertTrue(disposed.isEmpty())
    }

    @Test fun cancellationBeforeDeliveryDisposesExactlyOnce() {
        val results = mutableListOf<String?>()
        val ticket = handoff.claim(null, { "resource" }, results::add)
        worker.drain()
        handoff.cancel(ticket)
        handoff.cancel(ticket)
        delivery.drain()
        worker.drain()
        assertTrue(results.isEmpty())
        assertEquals(listOf("resource"), disposed)
    }

    @Test fun failedWarmupIsRetriedForThePlayer() {
        val ticket = handoff.prepare("source") { throw IllegalStateException() }
        worker.drain()
        assertTrue(handoff.handoff(ticket))
        val results = mutableListOf<String?>()
        handoff.claim("source", { "retry" }, results::add)
        worker.drain()
        delivery.drain()
        assertEquals(listOf("retry"), results)
    }

    @Test fun failedPlayerCreationIsReported() {
        val results = mutableListOf<String?>()
        handoff.claim(null, { throw IllegalStateException() }, results::add)
        worker.drain()
        delivery.drain()
        assertEquals(listOf<String?>(null), results)
    }
}
