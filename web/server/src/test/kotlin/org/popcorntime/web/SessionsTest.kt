package org.popcorntime.web

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SessionsTest {
    private fun session() = PlaybackSession("test", PlayableSource("test"))

    @Test fun videoWaitsForPreparationAndResumesWhenReady() {
        val session = session()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val started = CountDownLatch(1)
            val result = worker.submit<Boolean> {
                started.countDown()
                session.awaitReady(5, TimeUnit.SECONDS)
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertFalse(result.isDone)
            session.markReady()
            assertTrue(result.get(5, TimeUnit.SECONDS))
            assertEquals("ready", session.state)
        } finally { worker.shutdownNow() }
    }

    @Test fun failureAndCancellationReleaseWaitingVideoRequests() {
        val failed = session()
        assertFalse(failed.awaitReady(1, TimeUnit.MILLISECONDS))
        failed.markFailed("Indisponível")
        assertFalse(failed.awaitReady(1, TimeUnit.SECONDS))
        assertEquals("error", failed.state)
        assertEquals("Indisponível", failed.error)

        val cancelled = session()
        cancelled.stop()
        cancelled.markReady()
        assertFalse(cancelled.awaitReady(1, TimeUnit.SECONDS))
        assertEquals("preparing", cancelled.state)
    }

    @Test fun stoppingWakesAnAlreadyWaitingRequest() {
        val session = session()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val started = CountDownLatch(1)
            val result = worker.submit<Boolean> {
                started.countDown()
                session.awaitReady(30, TimeUnit.SECONDS)
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            session.stop()
            assertFalse(result.get(2, TimeUnit.SECONDS))
        } finally { worker.shutdownNow() }
    }
}
