// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.content.preferences.ServiceEndpoints
import butter.droid.base.torrent.DownloadItem
import butter.droid.base.torrent.DownloadFileProvider
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.StorageUtils
import butter.droid.base.vlc.RemotePlaybackBridge
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.popcorntime.shared.LibraryKey
import org.popcorntime.shared.LibraryKind
import org.popcorntime.shared.LibraryRecord
import java.util.UUID
import java.io.File

@RunWith(AndroidJUnit4::class)
class ProfilePlaybackProtectionTest {
    @Test fun childBlocksUnknownAndRestrictedMediaAndInvalidatesPreviousPlayback() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val original = LibraryStore.activeProfileId(context)
        assumeFalse(LibraryStore.hasPin(context))
        assumeFalse(LibraryStore.activeProfile(context).child)
        assumeFalse(RemotePlaybackBridge.snapshot() != null)
        val pin = "8274"
        val catalog = ServiceEndpoints.catalog(context)
        val devices = PairedDevices(context)
        val enabled = devices.enabled
        val peer = PairedDevices.Device("c".repeat(64), "Test", original)
        val previous = devices.find(peer.fingerprint)
        assertTrue(LibraryStore.setPin(context, null, pin))
        var child: String? = null
        var session: String? = null
        var testFile: File? = null
        try {
            child = LibraryStore.createProfile(context, "Test ${UUID.randomUUID()}", true, 10, pin)?.id
            assertNotNull(child)
            val childId = child!!
            fun movie(rating: String?) = Movie().apply {
                videoId = "profile-test-${UUID.randomUUID()}"; title = "Test"; certification = rating
            }
            val safe = movie("G")
            val restricted = movie("R")
            val unknown = movie(null)
            val torrent = Media.Torrent().apply { url = "magnet:?xt=test"; file = "test.mp4" }
            val adultDownload = DownloadItem.fromStreamInfo(StreamInfo(safe, null, null, null), torrent)
                .apply { assignProfile(original) }
            testFile = File.createTempFile("profile-test-", ".mp4", StorageUtils.getDownloadDirectory(context))
            val downloadFile = testFile!!
            adultDownload.apply { setStatus(DownloadItem.COMPLETED); setFilePath(downloadFile.absolutePath) }
            assertTrue(adultDownload.isAuthorizedFor(context))
            assertTrue(DownloadFileProvider.isAuthorizedDownload(context, downloadFile, listOf(adultDownload)))
            assertFalse(DownloadFileProvider.isAuthorizedDownload(context, downloadFile, emptyList()))
            devices.save(peer)
            devices.enabled = true
            assertTrue(PairingOperations.authorized(context, peer))
            var pauses = 0
            instrumentation.runOnMainSync {
                session = RemotePlaybackBridge.attach({ LibraryStore.activeProfileId(context) == original },
                    {}, { pauses++ }, {})
                RemotePlaybackBridge.publish(RemotePlaybackBridge.State(session!!, "test", 1000, 10000,
                    true, true, true, original))
                assertTrue(LibraryStore.switchProfile(context, childId))
                assertEquals(1, pauses)
                assertNull(RemotePlaybackBridge.snapshot())
                RemotePlaybackBridge.play(session!!)
            }
            assertFalse(LibraryStore.allows(context, null))
            assertFalse(LibraryStore.allows(context, unknown))
            assertFalse(LibraryStore.allows(context, restricted))
            assertTrue(LibraryStore.allows(context, safe))
            val seriesId = "series-${UUID.randomUUID()}"
            val series = Show().apply { videoId = seriesId; imdbId = seriesId; ageRating = "R" }
            val safeEpisode = Episode().apply {
                videoId = "episode-${UUID.randomUUID()}"; imdbId = seriesId; ageRating = "G"
            }
            assertFalse(LibraryStore.allowsEpisode(context, series, safeEpisode, childId))
            val blockedEpisodeDownload = DownloadItem.fromStreamInfo(StreamInfo(safeEpisode, series, null, null, null, null), torrent)
                .apply { assignProfile(childId, automatic = true); setShowForAuthorization(series) }
            val restoredEpisodeDownload = DownloadItem.fromJson(blockedEpisodeDownload.toJson())
            assertFalse(restoredEpisodeDownload.isAuthorizedFor(context, childId))
            series.ageRating = "G"
            assertTrue(LibraryStore.allowsEpisode(context, series, safeEpisode, childId))
            val allowedEpisodeDownload = DownloadItem.fromStreamInfo(StreamInfo(safeEpisode, series, null, null, null, null), torrent)
                .apply { assignProfile(childId, automatic = true); setShowForAuthorization(series) }
            assertTrue(DownloadItem.fromJson(allowedEpisodeDownload.toJson()).isAuthorizedFor(context, childId))
            assertFalse(LibraryStore.allowsEpisode(context, series, safeEpisode, original))
            assertFalse(adultDownload.isAuthorizedFor(context))
            assertFalse(DownloadFileProvider.isAuthorizedDownload(context, downloadFile, listOf(adultDownload)))
            assertFalse(PairingOperations.authorized(context, peer))
            assertEquals("error", PairingOperations.handle(context, peer, PairingWire.message("state")).optString("operation"))
            ServiceEndpoints.save(context, "https://untrusted.invalid/", null, null, null)
            assertEquals(catalog, ServiceEndpoints.catalog(context))
            val childDownload = DownloadItem.fromStreamInfo(StreamInfo(safe, null, null, null), torrent)
                .apply { assignProfile(childId); setStatus(DownloadItem.COMPLETED); setFilePath(downloadFile.absolutePath) }
            assertTrue(childDownload.isAuthorizedFor(context))
            assertTrue(DownloadFileProvider.isAuthorizedDownload(context, downloadFile, listOf(childDownload)))
            assertFalse(LibraryStore.applyRecord(context, original,
                LibraryRecord(LibraryKey("catalog:0", LibraryKind.MOVIE, "tt1234567"), updatedAt = 1)))
            assertFalse(LibraryStore.switchProfile(context, original))
        } finally {
            instrumentation.runOnMainSync { session?.let { RemotePlaybackBridge.detach(it) } }
            if (LibraryStore.activeProfileId(context) != original) LibraryStore.switchProfile(context, original, pin)
            child?.let { LibraryStore.deleteProfile(context, it, pin) }
            devices.remove(peer.fingerprint)
            if (previous != null) devices.save(previous)
            devices.enabled = enabled
            testFile?.delete()
            context.getSharedPreferences("streaming-library", 0).edit().remove("pin").remove("salt").commit()
        }
    }
}
