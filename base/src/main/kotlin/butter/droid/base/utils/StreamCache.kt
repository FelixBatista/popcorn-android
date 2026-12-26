// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.system.ErrnoException
import android.system.Os
import java.io.File
import java.io.IOException
import java.util.UUID
import java.security.MessageDigest
import java.util.concurrent.Executors
import org.popcorntime.shared.StorageReserve
import timber.log.Timber

/** Isolated streaming sessions. Library downloads and unmarked directories are never reclaimed. */
internal object StreamCache {
    private const val MARKER = ".popcorntime-stream-cache-v2"
    private const val CONTENT = "Popcorn Time temporary stream v2"
    private val active = mutableSetOf<File>()
    private val cleanup = Executors.newSingleThreadExecutor()

    @Synchronized fun acquire(root: File, reuseKey: String? = null): File {
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Não foi possível criar o cache")
        val canonical = root.canonicalFile
        val reusable = reuseKey?.let { key ->
            val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            File(canonical, "session-$hash")
        }
        if (reusable != null && reusable !in active && reusable.isDirectory &&
            reusable.canonicalFile == reusable.absoluteFile && owned(reusable)) {
            active.add(reusable)
            reusable.setLastModified(System.currentTimeMillis())
            return reusable
        }
        val directory = if (reusable != null && !reusable.exists()) reusable else File(canonical, "session-${UUID.randomUUID()}")
        if (!directory.mkdir()) throw IOException("Não foi possível criar a sessão de cache")
        try { File(directory, MARKER).writeText(CONTENT) }
        catch (error: IOException) { directory.delete(); throw error }
        active.add(directory)
        reclaim(canonical, onlyIfLow = true)
        return directory
    }

    private fun owned(directory: File): Boolean {
        val marker = File(directory, MARKER)
        return marker.canonicalFile == marker.absoluteFile && marker.isFile &&
            marker.length() == CONTENT.length.toLong() && marker.readText() == CONTENT
    }

    @Synchronized fun release(directory: File?, remove: Boolean) {
        if (directory == null) return
        val canonical = try { directory.canonicalFile } catch (_: IOException) { return }
        active.remove(canonical)
        if (remove) cleanup.execute { removeOwned(canonical) }
    }

    fun reclaim(root: File, onlyIfLow: Boolean, volume: File? = null) {
        cleanup.execute {
            try {
                val canonical = root.canonicalFile
                // A download can live on a different volume from the stream cache.
                // Only reclaim when doing so can free space on the affected volume.
                if (volume != null && (!canonical.isDirectory ||
                    Os.stat(canonical.path).st_dev != Os.stat(volume.path).st_dev)) return@execute
                val candidates = canonical.listFiles()?.filter { it.name.startsWith("session-") }
                    ?.sortedBy { it.lastModified() }.orEmpty()
                for (directory in candidates) {
                    if (onlyIfLow && StorageReserve.canWrite(canonical.usableSpace)) break
                    removeOwned(directory)
                }
            } catch (error: ErrnoException) { Timber.w(error, "Could not inspect cache volume") }
            catch (error: IOException) { Timber.w(error, "Could not inspect stream cache") }
            catch (error: SecurityException) { Timber.w(error, "Could not inspect stream cache") }
        }
    }

    private fun removeOwned(directory: File) {
        try {
            val isolated: File
            synchronized(this) {
                val canonical = directory.canonicalFile
                if (canonical != directory.absoluteFile || canonical in active || !canonical.isDirectory ||
                    !canonical.name.startsWith("session-")) return
                if (!owned(canonical)) return
                isolated = File(canonical.parentFile, "${canonical.name}.cleanup-${UUID.randomUUID()}")
                if (!canonical.renameTo(isolated)) return
            }
            FileUtils.recursiveDelete(isolated)
        } catch (error: IOException) { Timber.w(error, "Could not clean stream cache") }
        catch (error: SecurityException) { Timber.w(error, "Could not clean stream cache") }
    }
}
