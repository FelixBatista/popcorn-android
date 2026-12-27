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

    @Test fun progressAndStallUseMonotonicPhaseChangesAndFreezeOnFailure() {
        val clock = java.util.concurrent.atomic.AtomicLong()
        fun advance(ms: Long) { clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(ms)) }
        val session = PlaybackSession("test", PlayableSource("test"), nanoTime = clock::get)
        val discovery = org.popcorntime.torrent.TorrentDiscovery(peers = 0, dhtRunning = true, dhtNodes = 23)
        fun observe(phase: String, progress: Float = 0f) {
            session.observe(org.popcorntime.torrent.TorrentObservation(phase, progress, discovery))
        }
        advance(2000)
        observe("metadata")
        advance(5000)
        assertEquals(5000L, session.snapshot().stalledMs)
        observe("metadata", 0.9f)
        assertEquals(0f, session.snapshot().progress, 0f)
        observe("buffering", 0.2f)
        advance(3000)
        observe("buffering", 0.1f)
        assertEquals(3000L, session.snapshot().stalledMs)
        observe("buffering", 0.4f)
        advance(1200)
        session.markFailed("Falhou", "buffer_timeout")
        val failed = session.snapshot()
        assertEquals("buffering", failed.phase)
        assertEquals("error", failed.state)
        assertEquals("buffer_timeout", failed.errorCode)
        assertEquals(0.4f, failed.progress, 0f)
        assertEquals(11200L, failed.elapsedMs)
        assertEquals(1200L, failed.stalledMs)
        assertEquals(discovery, failed.discovery)
        advance(20000)
        observe("ready", 1f)
        assertEquals(failed, session.snapshot())
    }

    @Test fun cancellingReadersAndLateReadyIsIdempotent() {
        val session = session()
        val cancelled = java.util.concurrent.atomic.AtomicInteger()
        session.registerReader { cancelled.incrementAndGet() }
        val detached = session.registerReader { fail("Detached reader was cancelled") }!!
        detached.close()
        session.stop()
        session.stop()
        session.markReady("http://127.0.0.1:1/video")
        assertEquals(1, cancelled.get())
        assertNull(session.registerReader { })
        assertEquals("preparing", session.snapshot().state)
        assertNull(session.upstream)
    }

    @Test fun stopBeforePlayAndRepeatedStopDoNotCreateASession() {
        val sessions = Sessions(java.nio.file.Path.of("."))
        val attempt = "a".repeat(32)
        val source = PlayableSource("fixture", fixtureFile = java.nio.file.Path.of("fixture.mp4"))
        try {
            sessions.stopAttempt(attempt)
            sessions.stopAttempt(attempt)
            try {
                sessions.start(source, attempt)
                fail("A cancelled attempt was admitted")
            } catch (e: ApiException) { assertEquals(409, e.status) }

            val next = "b".repeat(32)
            val first = sessions.start(source, next)
            assertEquals(first.id, sessions.start(source, next).id)
            assertTrue(first.awaitReady(2, TimeUnit.SECONDS))
            sessions.stopAttempt(next)
            sessions.stop(first.id)
            try {
                sessions.get(first.id)
                fail("Stopped session remains accessible")
            } catch (e: ApiException) { assertEquals(404, e.status) }
            try {
                sessions.start(source, next)
                fail("A stopped attempt was admitted again")
            } catch (e: ApiException) { assertEquals(409, e.status) }
        } finally { sessions.close() }
    }

    @Test fun unaccessedNewAttemptsAreReapedAndSlotsCanBeReused() {
        val clock = java.util.concurrent.atomic.AtomicLong()
        val sessions = Sessions(java.nio.file.Path.of("."), nanoTime = clock::get)
        val source = PlayableSource("fixture", fixtureFile = java.nio.file.Path.of("fixture.mp4"))
        try {
            val a = sessions.start(source, "a".repeat(32))
            val b = sessions.start(source, "b".repeat(32))
            assertTrue(a.awaitReady(2, TimeUnit.SECONDS))
            assertTrue(b.awaitReady(2, TimeUnit.SECONDS))
            try {
                sessions.start(source, "c".repeat(32))
                fail("A third active session was admitted")
            } catch (e: ApiException) { assertEquals(409, e.status) }
            clock.set(TimeUnit.SECONDS.toNanos(16))
            sessions.reap()
            for (id in listOf(a.id, b.id)) {
                try {
                    sessions.get(id)
                    fail("Unaccessed session was not reaped")
                } catch (e: ApiException) { assertEquals(404, e.status) }
            }
            val replacement = sessions.start(source, "c".repeat(32))
            assertTrue(replacement.awaitReady(2, TimeUnit.SECONDS))
        } finally { sessions.close() }
    }

    @Test fun replacementWaitsForCancelledEngineToFinishWithoutBlockingStart() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val sessions = Sessions(java.nio.file.Path.of("."), torrentFactory = { _, _, _, _, _ ->
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            throw IllegalStateException("Synthetic failure")
        })
        try {
            val original = sessions.start(PlayableSource("torrent", magnet = "magnet:test"), "a".repeat(32))
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            sessions.stop(original.id)
            val next = sessions.start(PlayableSource("fixture", fixtureFile = java.nio.file.Path.of("fixture.mp4")), "b".repeat(32))
            assertFalse(next.awaitReady(100, TimeUnit.MILLISECONDS))
            release.countDown()
            assertTrue(next.awaitReady(2, TimeUnit.SECONDS))
            assertEquals("preparing", original.state)
        } finally {
            release.countDown()
            sessions.close()
        }
    }
}
