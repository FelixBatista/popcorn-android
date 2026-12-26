// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.desktop

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class DesktopThumbnailsTest {
    @Test fun cachesByFileVersionAndTimeWithBoundedCapacity() = runBlocking {
        val dir = Files.createTempDirectory("popcorn-thumbnails")
        try {
            val file = dir.resolve("video.avi").toFile().apply { writeText("first") }
            val calls = mutableListOf<Long>()
            val thumbnails = DesktopThumbnails({ _, time ->
                calls.add(time)
                BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB)
            }, capacity = 2)
            assertNotNull(thumbnails.load(file, 100))
            assertNotNull(thumbnails.load(file, 1_900))
            assertNotNull(thumbnails.load(file, 2_500))
            assertNotNull(thumbnails.load(file, 4_000))
            assertNotNull(thumbnails.load(file, 0))
            file.appendText(" changed")
            assertNotNull(thumbnails.load(file, 0))
            thumbnails.clear()
            assertNotNull(thumbnails.load(file, 0))
            assertNull(thumbnails.load(dir.resolve("missing.avi").toFile(), 0))
            assertNull(thumbnails.load(file, -1))
            assertEquals(listOf(0L, 2000L, 4000L, 0L, 0L, 0L), calls)
        } finally { dir.toFile().deleteRecursively() }
    }

    @Test fun cancellationReleasesTheOnlyDecoderBeforeTheNextRequest() = runBlocking {
        val file = Files.createTempFile("popcorn-thumbnail", ".avi").toFile()
        try {
            val started = CompletableDeferred<Unit>()
            val active = AtomicInteger()
            val peak = AtomicInteger()
            val thumbnails = DesktopThumbnails({ _, time ->
                val count = active.incrementAndGet()
                peak.updateAndGet { maxOf(it, count) }
                try {
                    if (time == 0L) {
                        started.complete(Unit)
                        awaitCancellation()
                    }
                    BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB)
                } finally { active.decrementAndGet() }
            })
            val first = launch { thumbnails.load(file, 0) }
            withTimeout(3_000) { started.await() }
            val second = async { thumbnails.load(file, 2_000) }
            first.cancelAndJoin()
            assertNotNull(withTimeout(3_000) { second.await() })
            assertEquals(1, peak.get())
            assertEquals(0, active.get())
        } finally { file.delete() }
    }

    /** Requires VLC 3, a display, and PLAN3_VLC_PREVIEW_SMOKE=1. */
    @Test fun nativeVlcDecodesTheRequestedLocalFrame() = runBlocking {
        assumeTrue(System.getenv("PLAN3_VLC_PREVIEW_SMOKE") == "1")
        val dir = Files.createTempDirectory("popcorn-vlc-thumbnail")
        try {
            val file = dir.resolve("synthetic.avi")
            SyntheticAvi.write(file)
            val thumbnails = DesktopThumbnails()
            val start = withTimeout(10_000) { thumbnails.load(file.toFile(), 0) }
            val later = withTimeout(10_000) { thumbnails.load(file.toFile(), 8_000) }
            assertNotNull(start)
            assertNotNull(later)
            assertTrue(later!!.width in 1..320 && later.height in 1..180)
            assertEquals(start!!.width, later.width)
            assertEquals(start.height, later.height)
            fun colors(image: BufferedImage): Int = (0 until image.height step 10).flatMap { y ->
                (0 until image.width step 10).map { x -> image.getRGB(x, y) }
            }.distinct().size
            assertTrue("The first frame should contain video pixels", colors(start) > 8)
            assertTrue("The requested frame should contain video pixels", colors(later) > 8)
            val differences = (0 until later.height step 10).sumOf { y ->
                (0 until later.width step 10).count { x -> start.getRGB(x, y) != later.getRGB(x, y) }
            }
            assertTrue("The requested frame must differ from the first frame", differences > 50)
        } finally { dir.toFile().deleteRecursively() }
    }
}
