// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Intent
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceSwitchTest {
    @Test fun rollbackRestoresPreviousSourceAndPositionOnlyOnce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val movie = Movie().apply { title = "Movie"; videoId = "test" }
        val previous = StreamInfo(movie, "magnet:old", null, "720p").apply { setVideoLocation("http://old") }
        val selected = previous.withSource("magnet:new", "new.mp4", "1080p")
        val launch = SourceSwitch.createIntent(context, "butter.droid.activities.StreamLoadingActivity",
            selected, previous, null, 0, 42_000, "profile", "token", paused = true)
        assertTrue(SourceSwitch.hasPrevious(launch))
        assertEquals(0L, SourceSwitch.position(launch))
        assertEquals("magnet:new", SourceSwitch.info(launch)?.getTorrentUrl())
        val rollback = requireNotNull(SourceSwitch.restoreIntent(context, launch, selected))
        assertFalse(SourceSwitch.hasPrevious(rollback))
        assertTrue(SourceSwitch.hasPosition(rollback))
        assertEquals(42_000L, SourceSwitch.position(rollback))
        assertTrue(SourceSwitch.startPaused(launch))
        assertTrue(SourceSwitch.startPaused(rollback))
        val restored = requireNotNull(SourceSwitch.info(rollback))
        assertEquals("magnet:old", restored.getTorrentUrl())
        assertNull(restored.getVideoLocation())
        assertNull(SourceSwitch.restoreIntent(context, rollback, restored))
        assertFalse(SourceSwitch.valid(context, rollback))
        val missingToken = Intent(launch).apply { removeExtra("source-switch.token") }
        assertFalse(SourceSwitch.valid(context, missingToken))
    }
}
