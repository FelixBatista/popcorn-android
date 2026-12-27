package org.popcorntime.desktop

import org.junit.Assert.*
import org.junit.Test
import org.popcorntime.shared.*
import java.nio.file.Files

class DesktopLibraryTest {
    private val movie = CatalogTitle("tt1", TitleType.MOVIE, "Aventura", certification = "12")
    private val unknown = CatalogTitle("tt2", TitleType.MOVIE, "Sem classificação")
    private val series = CatalogTitle("tt3", TitleType.SERIES, "Série", certification = "10",
        episodes = listOf(Episode("tt3:1:1", 1, 1, "Piloto")))

    @Test fun artworkAndRuntimeSurviveLibraryRestart() {
        val root = Files.createTempDirectory("popcorn-desktop-artwork")
        try {
            val store = AppStore(root)
            val title = movie.copy(background = "https://example.com/background.jpg", runtime = "112 min")
            DesktopLibrary(store).mark(title, later = true)
            store.flush()
            val restored = DesktopLibrary(AppStore(root)).entries().single().title
            assertEquals(title.background, restored.background)
            assertEquals(title.runtime, restored.runtime)
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun profilesAndCollectionsSurviveRestartAndRestrictUnknownRatings() {
        val root = Files.createTempDirectory("popcorn-desktop-library")
        try {
            val store = AppStore(root)
            val library = DesktopLibrary(store)
            val pin = "1234".toCharArray()
            assertTrue(library.setPin(pin))
            assertTrue(library.createProfile("Criança", true, 12, pin))
            val child = library.profiles().single { it.child }
            library.mark(movie, favorite = true, later = true)
            val movieKey = library.entries().single().record.key
            library.addToCollection("Filmes", movieKey)
            assertFalse(library.switchProfile("missing", pin))
            assertTrue(library.switchProfile(child.id, charArrayOf()))
            assertTrue(library.allows(movie))
            assertFalse(library.allows(unknown))
            assertTrue(library.entries().isEmpty())
            library.mark(unknown, favorite = true)
            assertTrue(library.entries().isEmpty())
            library.mark(movie, later = true)
            assertFalse(library.switchProfile(DesktopLibrary.DEFAULT_PROFILE, "9999".toCharArray()))
            assertEquals(child.id, library.activeId)
            store.flush()
            val restored = DesktopLibrary(AppStore(root))
            assertEquals(child.id, restored.activeId)
            assertEquals(1, restored.entries().size)
            assertTrue(restored.switchProfile(DesktopLibrary.DEFAULT_PROFILE, pin))
            assertTrue(restored.entries().single().record.favorite)
            assertEquals(1, restored.collection("Filmes").size)
            assertFalse(restored.deleteProfile(child.id, "9999".toCharArray()))
            assertTrue(restored.deleteProfile(child.id, pin))
            assertEquals(1, restored.profiles().size)
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun legacyImportRequiresMatchingIdentityAndNeverOverridesNewProgress() {
        val root = Files.createTempDirectory("popcorn-desktop-migration")
        try {
            val legacy = AppStore(root)
            legacy.savePosition("tt1", 12_345)
            legacy.savePosition("tt3:1:1", 8_000)
            legacy.flush()
            val store = AppStore(root)
            val library = DesktopLibrary(store)
            val movieKey = library.key(movie, movie.id, "edition")
            assertEquals(12_345L, library.resumePosition("default", movie, movie.id, movieKey, movie.id))
            assertEquals(12_345L, store.position("tt1"))
            assertEquals(0L, library.entries().single { it.record.key == movieKey }.record.watchedAt)
            library.checkpoint("default", movie, movie.id, movieKey, 3_000, 20_000, false)
            assertEquals(3_000L, library.resumePosition("default", movie, movie.id, movieKey, movie.id))
            val wrong = library.key(series, "wrong", "edition")
            assertEquals(0L, library.resumePosition("default", series, "wrong", wrong, "tt3:1:1"))
            val episode = library.key(series, "tt3:1:1", "edition")
            assertEquals(8_000L, library.resumePosition("default", series, "tt3:1:1", episode, "tt3:1:1"))
            store.flush()
            val restored = DesktopLibrary(AppStore(root))
            assertEquals(3_000L, restored.resumePosition("default", movie, movie.id, movieKey, movie.id))
            val record = restored.entries().single { it.record.key == episode }.record
            restored.removeFromContinue(episode)
            val after = restored.entries().single { it.record.key == episode }.record
            assertEquals(record.positionMs, after.positionMs)
            assertFalse(after.continueWatching)
            restored.clearHistory()
            val cleared = restored.entries().single { it.record.key == episode }.record
            assertEquals(0L, cleared.watchedAt)
            assertEquals(record.positionMs, cleared.positionMs)
            assertEquals(after.continueWatching, cleared.continueWatching)
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun clearingHistoryPreservesProgressAndCompletionAcrossRestart() {
        val root = Files.createTempDirectory("popcorn-desktop-history")
        try {
            val store = AppStore(root)
            val library = DesktopLibrary(store)
            val movieKey = library.key(movie, movie.id, "cut")
            val episodeKey = library.key(series, "tt3:1:1", "cut")
            library.checkpoint("default", movie, movie.id, movieKey, 4_000, 20_000, false)
            library.checkpoint("default", series, "tt3:1:1", episodeKey, 20_000, 20_000, true)
            val before = library.entries().associate { it.record.key to it.record }
            assertTrue(before.getValue(movieKey).watchedAt > 0)
            assertTrue(before.getValue(movieKey).continueWatching)
            assertTrue(before.getValue(episodeKey).completed)
            assertEquals(0L, before.getValue(episodeKey).positionMs)
            library.clearHistory()
            store.flush()
            val restored = DesktopLibrary(AppStore(root)).entries().associate { it.record.key to it.record }
            for ((key, old) in before) {
                val record = restored.getValue(key)
                assertEquals(0L, record.watchedAt)
                assertEquals(old.positionMs, record.positionMs)
                assertEquals(old.completed, record.completed)
                assertEquals(old.continueWatching, record.continueWatching)
                assertTrue(record.updatedAt > old.updatedAt)
            }
            library.checkpoint("default", movie, movie.id, movieKey, 0, null, false)
            assertEquals(0L, library.entries().single { it.record.key == movieKey }.record.watchedAt)
            library.checkpoint("default", movie, movie.id, movieKey, 5_000, 20_000, false)
            assertTrue(library.entries().single { it.record.key == movieKey }.record.watchedAt > 0)
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun queuePersistsProfileAndEditionMetadata() {
        val root = Files.createTempDirectory("popcorn-desktop-queue")
        try {
            val store = AppStore(root)
            val download = Download("id", "Episódio", "magnet:?xt=test", 3, DownloadPhase.QUEUED,
                profileId = "child", mediaId = "episode", titleId = "series", automatic = true, sizeBytes = 1234)
            store.saveDownloads(listOf(download))
            assertEquals(download, AppStore(root).downloads().single())
        } finally { root.toFile().deleteRecursively() }
    }
}
