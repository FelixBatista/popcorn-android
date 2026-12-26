package butter.droid.base.torrent

import android.app.Activity
import android.net.Uri
import android.widget.Toast
import butter.droid.base.R
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Copies a granted content URI to private storage before handing it to the torrent engine. */
object TorrentSourceResolver {
    private const val MAX_TORRENT_BYTES = 8L * 1024 * 1024
    fun interface Callback { fun onResolved(location: String) }

    @JvmStatic fun resolve(activity: Activity, uri: Uri, callback: Callback) {
        if (!"content".equals(uri.scheme, ignoreCase = true)) {
            callback.onResolved(uri.toString())
            return
        }
        Thread({
            var copy: File? = null
            try {
                val directory = File(activity.cacheDir, "torrent-inputs")
                if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create cache")
                val result = File.createTempFile("input-", ".torrent", directory)
                copy = result
                activity.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(result).use { output ->
                        val buffer = ByteArray(8192)
                        var size = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            size += count
                            if (size > MAX_TORRENT_BYTES) throw IOException("Torrent exceeds size limit")
                            output.write(buffer, 0, count)
                        }
                    }
                } ?: throw IOException("Cannot open torrent")
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) result.delete()
                    else callback.onResolved(Uri.fromFile(result).toString())
                }
            } catch (_: IOException) {
                copy?.delete()
                failed(activity)
            } catch (_: SecurityException) {
                copy?.delete()
                failed(activity)
            }
        }, "torrent-import").start()
    }

    private fun failed(activity: Activity) = activity.runOnUiThread {
        if (!activity.isFinishing && !activity.isDestroyed) {
            Toast.makeText(activity, R.string.torrent_open_failed, Toast.LENGTH_LONG).show()
            activity.finish()
        }
    }
}
