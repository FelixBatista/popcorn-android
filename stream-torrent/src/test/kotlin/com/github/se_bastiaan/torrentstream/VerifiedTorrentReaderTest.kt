// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.se_bastiaan.torrentstream

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class VerifiedTorrentReaderTest {
    @Test fun closingReleasesReaderResourcesOnlyOnce() {
        val file = File.createTempFile("probe-close", ".bin")
        try {
            var closes = 0
            val reader = VerifiedTorrentReader(RandomAccessFile(file, "r"), 1, 0, 1,
                { 1 }, { false }, {}, { closes++ })
            reader.close()
            reader.close()
            assertEquals(1, closes)
        } finally { file.delete() }
    }

    @Test fun readsOnlyVerifiedPiecesAndSupportsOffsetsAboveFourGiB() {
        val file = File.createTempFile("plan1-sparse", ".bin")
        try {
            val offset = (1L shl 32) + 32
            RandomAccessFile(file, "rw").use { it.seek(offset); it.write(byteArrayOf(7, 8, 9)) }
            val reader = VerifiedTorrentReader(RandomAccessFile(file, "r"), offset + 3, offset, 3,
                { minOf(it + 2, offset + 3) }, { true }, {})
            val bytes = ByteArray(9)
            assertEquals(2, reader.read(bytes))
            assertEquals(1, reader.read(bytes, 2, 7))
            assertEquals(-1, reader.read())
            assertArrayEquals(byteArrayOf(7, 8, 9), bytes.copyOf(3))
            reader.close()
        } finally { file.delete() }
    }

    @Test fun closingWakesAnUnavailableReaderWithoutReturningEof() {
        val file = File.createTempFile("plan1-wait", ".bin")
        val entered = CountDownLatch(1)
        val exited = CountDownLatch(1)
        var cancelled = false
        try {
            RandomAccessFile(file, "rw").use { it.setLength(8) }
            val reader = VerifiedTorrentReader(RandomAccessFile(file, "r"), 8, 0, 8,
                { 8 }, { entered.countDown(); false }, {})
            val thread = Thread {
                try { reader.read() } catch (_: InterruptedIOException) { cancelled = true }
                finally { exited.countDown() }
            }
            thread.start()
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            reader.close()
            assertTrue(exited.await(2, TimeUnit.SECONDS))
            assertTrue(cancelled)
        } finally { file.delete() }
    }

    @Test fun outOfOrderPiecesWaitForTheRequestedRegion() {
        val file = File.createTempFile("plan1-order", ".bin")
        try {
            file.writeBytes(byteArrayOf(1, 2, 3, 4))
            val present = booleanArrayOf(false, true)
            val reader = VerifiedTorrentReader(RandomAccessFile(file, "r"), 4, 2, 2,
                { minOf(4, (it / 2 + 1) * 2) }, { present[(it / 2).toInt()] }, {})
            assertEquals(3, reader.read())
            assertEquals(4, reader.read())
            assertEquals(-1, reader.read())
            reader.close()
        } finally { file.delete() }
    }

    @Test fun missingPieceResumesAfterVerification() {
        val file = File.createTempFile("plan1-resume", ".bin")
        val worker = Executors.newSingleThreadExecutor()
        val requested = CountDownLatch(1)
        val verified = AtomicBoolean(false)
        try {
            file.writeBytes(byteArrayOf(42))
            val reader = VerifiedTorrentReader(RandomAccessFile(file, "r"), 1, 0, 1,
                { 1 }, { requested.countDown(); verified.get() }, {})
            try {
                val result = worker.submit<Int> { reader.read() }
                assertTrue(requested.await(2, TimeUnit.SECONDS))
                assertFalse(result.isDone)
                verified.set(true)
                reader.wake()
                assertEquals(42, result.get(2, TimeUnit.SECONDS).toInt())
                assertEquals(-1, reader.read())
            } finally { reader.close() }
        } finally { worker.shutdownNow(); file.delete() }
    }

    @Test fun diskErrorsAreReportedAsErrors() {
        val file = File.createTempFile("plan1-io-error", ".bin")
        try {
            val handle = RandomAccessFile(file, "r")
            handle.close()
            val reader = VerifiedTorrentReader(handle, 1, 0, 1, { 1 }, { true }, {})
            try {
                reader.read()
                fail("A disk error must not be reported as EOF")
            } catch (_: IOException) {
                // The caller can distinguish a failed disk read from the end of the video.
            } finally { reader.close() }
        } finally { file.delete() }
    }
}
