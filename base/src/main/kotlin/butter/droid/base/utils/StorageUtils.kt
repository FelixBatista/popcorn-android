// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException

/** Resolves writable app-owned storage across phones, TVs and devices without shared storage. */
object StorageUtils {
    const val SD_CARD = "sdCard"
    const val EXTERNAL_SD_CARD = "externalSdCard"

    @JvmStatic fun getAllStorageLocations(context: Context): Map<String, File> {
        val locations = linkedMapOf<String, File>()
        for (root in distinctStorageRoots(ContextCompat.getExternalFilesDirs(context, null).asIterable())) {
            val key = when (locations.size) {
                0 -> SD_CARD
                1 -> EXTERNAL_SD_CARD
                else -> "${SD_CARD}_${locations.size}"
            }
            locations[key] = root
        }
        if (locations.isEmpty()) locations[SD_CARD] = context.filesDir
        return locations
    }

    /** Compare paths without reading directory contents, which may be slow or empty on separate volumes. */
    internal fun distinctStorageRoots(roots: Iterable<File?>): List<File> {
        val seen = mutableSetOf<String>()
        return roots.filterNotNull().filter { root ->
            if (!root.isDirectory || !root.canWrite()) return@filter false
            val path = try { root.canonicalPath } catch (_: IOException) { root.absolutePath }
            seen.add(path)
        }
    }

    private fun available(directory: File): Long =
        try { StatFs(directory.absolutePath).availableBytes } catch (_: IllegalArgumentException) { 0 }

    @JvmStatic fun getAvailableInternalMemorySize() = available(Environment.getDataDirectory())

    @JvmStatic fun getAvailableExternalMemorySize(): Long =
        if (Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED)
            available(Environment.getExternalStorageDirectory()) else 0

    private fun writable(directory: File?): File? {
        if (directory == null) return null
        return try {
            if ((directory.isDirectory || directory.mkdirs()) && directory.canWrite()) directory else null
        } catch (_: SecurityException) { null }
    }

    @JvmStatic fun getIdealCacheDirectory(context: Context): File =
        writable(context.cacheDir) ?: writable(context.externalCacheDir) ?: context.cacheDir

    @JvmStatic fun getDownloadDirectory(context: Context): File {
        val external = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        return writable(external?.let { File(it, "Popcorntime") })
            ?: writable(File(context.filesDir, "Popcorntime"))
            ?: File(context.filesDir, "Popcorntime")
    }

    @JvmStatic fun getInternalSdCardPath(): String? = System.getenv("EXTERNAL_STORAGE")
    @JvmStatic fun getExternalSdCardPath(): String? = System.getenv("SECONDARY_STORAGE")

    @JvmStatic fun formatSize(size: Int): String {
        var value = size
        var suffix = ""
        if (value >= 1024) {
            value /= 1024
            suffix = "KB"
            if (value >= 1024) {
                value /= 1024
                suffix = "MB"
            }
        }
        val text = value.toString()
        val grouped = if (value < 0) text else text.reversed().chunked(3).joinToString(",").reversed()
        return grouped + suffix
    }
}
