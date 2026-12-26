package org.popcorntime.desktop

import org.popcorntime.shared.Download
import org.popcorntime.shared.DownloadPhase
import org.popcorntime.shared.DownloadPolicy
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties

/** A small, versioned store. Replacing the file atomically protects it during a shutdown. */
class AppStore(val directory: Path) {
    private val file = directory.resolve("state.properties")
    private val values = Properties()

    init {
        if (Files.isRegularFile(file)) Files.newInputStream(file).use(values::load)
    }

    @Synchronized fun setting(key: String, default: String): String = values.getProperty(key, default)

    @Synchronized fun setSetting(key: String, value: String) {
        values.setProperty(key, value)
    }

    @Synchronized fun position(id: String): Long = values.getProperty("position." + id)?.toLongOrNull()?.coerceAtLeast(0) ?: 0

    @Synchronized fun savePosition(id: String, positionMs: Long) {
        values.setProperty("position." + id, positionMs.coerceAtLeast(0).toString())
    }

    @Synchronized fun configure(catalog: String, streams: String) {
        values.setProperty("catalog", catalog)
        values.setProperty("streams", streams)
    }

    @Synchronized fun downloads(): List<Download> =
        values.getProperty("download.ids", "").split(',').filter { it.isNotBlank() }.mapNotNull { id ->
            val prefix = "download." + id + "."
            val source = values.getProperty(prefix + "source") ?: return@mapNotNull null
            val phase = runCatching { DownloadPhase.valueOf(values.getProperty(prefix + "phase", "PAUSED")) }
                .getOrDefault(DownloadPhase.PAUSED)
            Download(id, values.getProperty(prefix + "title", id), source,
                values.getProperty(prefix + "index")?.toIntOrNull(),
                DownloadPolicy.restorePhase(phase),
                values.getProperty(prefix + "progress")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f,
                values.getProperty(prefix + "path"),
                profileId = values.getProperty(prefix + "profile", "default"),
                mediaId = values.getProperty(prefix + "media"),
                titleId = values.getProperty(prefix + "titleId"),
                automatic = values.getProperty(prefix + "automatic") == "true",
                sizeBytes = values.getProperty(prefix + "size")?.toLongOrNull())
        }

    @Synchronized fun saveDownloads(downloads: List<Download>) {
        values.stringPropertyNames().filter { it.startsWith("download.") }.forEach(values::remove)
        values.setProperty("download.ids", downloads.joinToString(",") { it.id })
        downloads.forEach { item ->
            val prefix = "download." + item.id + "."
            values.setProperty(prefix + "title", item.title)
            values.setProperty(prefix + "source", item.source)
            values.setProperty(prefix + "phase", item.phase.name)
            values.setProperty(prefix + "progress", item.progress.toString())
            item.fileIndex?.let { values.setProperty(prefix + "index", it.toString()) }
            item.path?.let { values.setProperty(prefix + "path", it) }
            values.setProperty(prefix + "profile", item.profileId)
            values.setProperty(prefix + "automatic", item.automatic.toString())
            item.mediaId?.let { values.setProperty(prefix + "media", it) }
            item.titleId?.let { values.setProperty(prefix + "titleId", it) }
            item.sizeBytes?.let { values.setProperty(prefix + "size", it.toString()) }
        }
        flush()
    }

    @Synchronized fun flush() {
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, "state-", ".tmp")
        try {
            Files.newOutputStream(temp).use { values.store(it, "Popcorn Time state v1") }
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    companion object {
        fun defaultDirectory(): Path {
            val home = System.getProperty("user.home")
            val base = if (System.getProperty("os.name").startsWith("Windows", true)) {
                System.getenv("LOCALAPPDATA") ?: Path.of(home, "AppData", "Local").toString()
            } else System.getenv("XDG_DATA_HOME") ?: Path.of(home, ".local", "share").toString()
            return Path.of(base, "popcorntime")
        }
    }
}
