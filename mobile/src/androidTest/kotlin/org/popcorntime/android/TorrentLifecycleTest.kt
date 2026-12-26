package org.popcorntime.android

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.se_bastiaan.torrentstream.TorrentOptions
import com.github.se_bastiaan.torrentstream.TorrentStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TorrentLifecycleTest {
    @Test fun reusesAndResumesTheNativeSession() {
        val options = TorrentOptions.Builder().saveLocation(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir).build()
        val stream = TorrentStream.init(options)
        try {
            awaitSession(stream, false)
            stream.pauseSession()
            awaitSession(stream, true)
            assertSame(stream, TorrentStream.init(options))
            awaitSession(stream, false)
        } finally { stream.stopStream(); stream.pauseSession() }
    }

    private fun awaitSession(stream: TorrentStream, paused: Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10000
        while (SystemClock.elapsedRealtime() < deadline) {
            val session = stream.getSessionManager()
            if (session != null && session.isRunning && session.isPaused == paused) return
            SystemClock.sleep(25)
        }
        assertNotNull("Session was not created", stream.getSessionManager())
        fail("Session did not reach paused=$paused")
    }
}
