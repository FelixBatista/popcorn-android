// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.utils

import java.io.File
import java.io.IOException
import java.util.UUID
import timber.log.Timber

/** Only directories created by this version can be cleared automatically. */
internal object StreamCache {
    private const val MARKER = ".popcorntime-stream-cache-v1"
    private const val MARKER_CONTENT = "Popcorn Time streaming cache v1"

    fun prepare(directory: File): File {
        try {
            if (directory.canonicalFile != directory.absoluteFile) return directory
            if (directory.mkdir()) {
                File(directory, MARKER).writeText(MARKER_CONTENT)
            }
        } catch (error: IOException) {
            Timber.w(error, "Could not mark stream cache")
        } catch (error: SecurityException) {
            Timber.w(error, "Could not mark stream cache")
        }
        return directory
    }

    fun clearOwned(directory: File) {
        try {
            if (directory.canonicalFile != directory.absoluteFile || !directory.isDirectory) return
            val marker = File(directory, MARKER)
            if (marker.canonicalFile != marker.absoluteFile || !marker.isFile || marker.length() != MARKER_CONTENT.length.toLong()) return
            if (marker.readText() != MARKER_CONTENT) return
            val isolated = File(directory.parentFile, "${directory.name}.cleanup-${UUID.randomUUID()}")
            if (!directory.renameTo(isolated)) {
                Timber.w("Could not isolate stream cache")
                return
            }
            Thread({ FileUtils.recursiveDelete(isolated) }, "stream-cache-cleanup").apply { isDaemon = true }.start()
        } catch (error: IOException) {
            Timber.w(error, "Could not inspect stream cache")
        } catch (error: SecurityException) {
            Timber.w(error, "Could not inspect stream cache")
        }
    }
}
