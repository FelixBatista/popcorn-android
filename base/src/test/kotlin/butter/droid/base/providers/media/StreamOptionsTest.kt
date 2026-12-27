// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media

import butter.droid.base.providers.media.models.Media
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamOptionsTest {
    private fun torrent(quality: String?, seeds: Int?, peers: Int?, size: Long = 0) = Media.Torrent().apply {
        this.quality = quality
        this.seeds = seeds
        this.peers = peers
        sizeBytes = size
    }

    @Test fun allVersionsAreOrderedBySeedsAcrossResolutionsAndLanguages() {
        val choices = listOf(
            StreamOptions.Choice("pt 4K", torrent("2160p", 4, 0)),
            StreamOptions.Choice("fr 1080p", torrent("1080p", 64, 100)),
            StreamOptions.Choice("en 720p", torrent("720p", null, 0)),
            StreamOptions.Choice("es 480p", torrent("480p", 0, 0)),
            StreamOptions.Choice("fr duplicate", torrent("1080p", 19, 0)),
        )
        val ordered = StreamOptions.bySeeders(choices, { it.torrent.seeds }) {
            if (it.key.startsWith("fr")) "fr" else it.key
        }
        assertEquals(listOf("fr 1080p", "pt 4K", "es 480p", "en 720p"), ordered.map { it.key })
        assertEquals(ordered, StreamOptions.bySeeders(choices.reversed(), { it.torrent.seeds }) {
            if (it.key.startsWith("fr")) "fr" else it.key
        })
    }

    @Test fun groupsAliasesAndOrdersByHealth() {
        val streams = linkedMapOf(
            "4k" to torrent("4K", 8, 2),
            "1080p" to torrent("1080p", 100, 8),
            "2160p (2)" to torrent("2160p", 15, 5),
            "2160p (3)" to torrent("2160p", 15, 3),
            "2k" to torrent(null, 2, null),
            "Other" to torrent(null, null, null)
        )
        val groups = StreamOptions.groups(streams)
        assertEquals(listOf("2160p", "1440p", "1080p", "Other"), groups.map { it.quality })
        assertEquals(listOf("2160p (3)", "2160p (2)", "4k"), groups.first().choices.map { it.key })
        assertEquals(7, StreamOptions.PAGE_SIZE)
    }

    @Test fun groupsUnknownQualitiesAndUsesKeysWhenQualityIsMissing() {
        val groups = StreamOptions.groups(mapOf(
            "4320p" to torrent(null, 1, 0),
            "WEB (2)" to torrent(null, 4, 0),
            "WEB (3)" to torrent(null, 7, 0)
        ))
        assertEquals(listOf("4320p", "Other"), groups.map { it.quality })
        assertEquals(listOf("WEB (3)", "WEB (2)"), groups.last().choices.map { it.key })
    }

    @Test fun healthRequiresEnoughSeedsAndAtLeastAsManySeedsAsPeers() {
        assertTrue(StreamOptions.isHealthy(torrent("720p", 5, 5)))
        assertFalse(StreamOptions.isHealthy(torrent("720p", 4, 0)))
        assertFalse(StreamOptions.isHealthy(torrent("720p", 5, 6)))
        assertFalse(StreamOptions.isHealthy(torrent("720p", null, null)))
    }

    @Test fun moreSeedersPrecedeHealthyStreamsWithinAResolution() {
        val group = StreamOptions.groups(mapOf(
            "1080p" to torrent("1080p", 100, 200),
            "1080p (2)" to torrent("1080p", 50, 5),
            "1080p (3)" to torrent("1080p", 20, 2)
        )).single()
        assertEquals(listOf("1080p", "1080p (2)", "1080p (3)"), group.choices.map { it.key })
    }

    @Test fun groupedVersionsPutKnownZeroBeforeUnknownAndBreakTiesDeterministically() {
        val streams = linkedMapOf(
            "1080p (3)" to torrent("1080p", null, 0),
            "1080p (2)" to torrent("1080p", 0, 3),
            "1080p" to torrent("1080p", 0, 1)
        )
        assertEquals(listOf("1080p", "1080p (2)", "1080p (3)"),
            StreamOptions.groups(streams).single().choices.map { it.key })
        assertEquals(StreamOptions.groups(streams), StreamOptions.groups(streams.entries.reversed().associate { it.toPair() }))
    }

    @Test fun parsesOptionalTorrentioCounts() {
        assertEquals(1234, TorrentioMetadata.seedCount("Movie 👤 1,234 👥 18"))
        assertEquals(18, TorrentioMetadata.peerCount("Movie 👤 1,234 👥 18"))
        assertEquals(7, TorrentioMetadata.seedCount("Seeders: 7 Leechers: 2"))
        assertEquals(2, TorrentioMetadata.peerCount("Seeders: 7 Leechers: 2"))
        assertEquals(0, TorrentioMetadata.peerCount("No peer counts"))
        assertNull(TorrentioMetadata.knownSeedCount("No seed counts"))
        assertNull(TorrentioMetadata.knownPeerCount("No peer counts"))
        assertEquals(0, TorrentioMetadata.knownSeedCount("Seeders: 0"))
    }
}
