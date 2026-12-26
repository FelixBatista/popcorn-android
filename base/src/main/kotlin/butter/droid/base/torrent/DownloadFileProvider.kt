// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.torrent

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.webkit.MimeTypeMap
import butter.droid.base.utils.StorageUtils
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale

/** Grants read access only to completed downloads authorized for the active profile. */
class DownloadFileProvider : ContentProvider() {
    override fun onCreate() = true

    @Throws(FileNotFoundException::class)
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Downloads are read-only")
        return ParcelFileDescriptor.open(decodeAndValidate(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = try {
        val extension = decodeAndValidate(uri).extension.lowercase(Locale.ROOT)
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "video/*"
    } catch (_: FileNotFoundException) {
        "application/octet-stream"
    }

    private fun decodeAndValidate(uri: Uri): File {
        val host = context ?: throw FileNotFoundException("Provider unavailable")
        val encoded = uri.lastPathSegment ?: throw FileNotFoundException("Invalid download URI")
        if (uri.scheme != "content" || uri.authority != host.packageName + AUTHORITY_SUFFIX || uri.pathSegments.size != 1)
            throw FileNotFoundException("Invalid download URI")
        return try {
            val path = String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_PADDING), Charsets.UTF_8)
            val file = File(path).canonicalFile
            val root = StorageUtils.getDownloadDirectory(host).canonicalFile
            if (!file.isFile || !file.path.startsWith(root.path + File.separator) ||
                !runCatching { isAuthorizedDownload(host, file, TorrentService.downloadSnapshot(host)) }.getOrDefault(false))
                throw FileNotFoundException("Download is outside managed storage")
            file
        } catch (_: IllegalArgumentException) {
            throw FileNotFoundException("Invalid download URI")
        } catch (_: IOException) {
            throw FileNotFoundException("Invalid download URI")
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private const val AUTHORITY_SUFFIX = ".downloads"

        internal fun isAuthorizedDownload(context: Context, file: File, items: List<DownloadItem>): Boolean =
            items.any { item ->
                item.isAuthorizedFor(context) && item.isFinishedFileAvailable() &&
                    runCatching { File(item.getFilePath()).canonicalFile == file.canonicalFile }.getOrDefault(false)
            }

        @JvmStatic fun getUri(context: Context, file: File): Uri {
            val path = Base64.encodeToString(file.absolutePath.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            return Uri.Builder().scheme("content").authority(context.packageName + AUTHORITY_SUFFIX)
                .appendPath(path).build()
        }
    }
}
