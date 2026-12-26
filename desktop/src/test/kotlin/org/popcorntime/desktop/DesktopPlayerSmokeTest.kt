package org.popcorntime.desktop

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.popcorntime.shared.PlaybackPhase
import org.popcorntime.shared.PlaybackState
import java.nio.file.Files
import javax.swing.JFrame
import javax.swing.SwingUtilities

/** Run with PLAN0_VLC_SMOKE=1 under a display and a VLC 3 installation. */
class DesktopPlayerSmokeTest {
    @Test fun playsPausesAndSeeksSyntheticVideo() {
        assumeTrue(System.getenv("PLAN0_VLC_SMOKE") == "1")
        val dir = Files.createTempDirectory("popcorn-vlc-test")
        val video = dir.resolve("test.avi")
        SyntheticAvi.write(video)
        lateinit var player: DesktopPlayer
        lateinit var frame: JFrame
        var cleanupPlayer: DesktopPlayer? = null
        var cleanupFrame: JFrame? = null
        fun <T> edt(block: () -> T): T {
            var result: Result<T>? = null
            SwingUtilities.invokeAndWait { result = runCatching(block) }
            return result!!.getOrThrow()
        }
        try {
            edt {
                player = DesktopPlayer().also { cleanupPlayer = it }
                frame = JFrame("VLC smoke test").apply {
                    setSize(640, 480)
                    add(player.component)
                    isVisible = true
                }.also { cleanupFrame = it }
                player.prepare(video.toString())
                player.play()
            }
            fun waitFor(predicate: (PlaybackState) -> Boolean): PlaybackState {
                val deadline = System.nanoTime() + 15_000_000_000L
                var state = edt { player.state() }
                while (!predicate(state) && System.nanoTime() < deadline) {
                    Thread.sleep(200)
                    state = edt { player.state() }
                }
                assertTrue("Unexpected state: " + state, predicate(state))
                return state
            }
            waitFor { it.phase == PlaybackPhase.PLAYING && it.positionMs > 500 }
            edt { player.pause() }
            waitFor { it.phase == PlaybackPhase.PAUSED }
            edt { player.seek(5000); player.play() }
            waitFor { it.phase == PlaybackPhase.PLAYING && it.positionMs >= 4500 }
        } finally {
            cleanupPlayer?.let { edt { it.close() } }
            cleanupFrame?.let { edt { it.dispose() } }
            dir.toFile().deleteRecursively()
        }
    }
}
