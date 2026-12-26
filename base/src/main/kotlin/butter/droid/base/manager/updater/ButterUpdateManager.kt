// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.manager.updater

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import butter.droid.base.BuildConfig
import butter.droid.base.Constants
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.CatalogJson
import butter.droid.base.utils.NetworkUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.VersionUtils
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.Observable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import javax.inject.Inject
import javax.inject.Singleton

/** Checks configured update feeds and installs only checksum-verified downloads. */
@Suppress("DEPRECATION")
@Singleton
class ButterUpdateManager @Inject constructor(
    context: Context, private val client: OkHttpClient, private val mapper: ObjectMapper,
) : Observable() {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val active = AtomicBoolean(false)
    @Volatile private var listener: Listener? = null
    private val interval = if (Constants.DEBUG_ENABLED) 3 * HOUR else 2 * DAY
    @Volatile private var lastUpdate = PrefUtils.get(context, LAST_UPDATE, 0L)
    private val version = try { context.packageManager.getPackageInfo(context.packageName, 0).versionCode }
        catch (_: Exception) { -1 }
    private val periodic = Runnable { checkUpdates(false) }

    fun interface Listener { fun updateAvailable(fileName: String) }

    init {
        val crc = CRC32().apply { update(context.packageName.toByteArray(Charsets.UTF_8)) }
        NOTIFICATION_ID = 0x808C049 + crc.value.toInt()
        val installed = File(context.applicationInfo.sourceDir).lastModified()
        if (installed > PrefUtils.get(context, SHA_TIME, 0L)) {
            val previous = PrefUtils.get(context, UPDATE_FILE, "")
            val managed = updateDirectory()?.let { File(it, APK_NAME) }
            if (managed != null && previous == managed.absolutePath) managed.delete()
            PrefUtils.remove(context, UPDATE_FILE)
            PrefUtils.save(context, SHA_TIME, System.currentTimeMillis())
        }
    }

    enum class CheckResult { AVAILABLE, CURRENT, UNAVAILABLE, FAILED, BUSY }

    fun setListener(value: Listener?) { listener = value }
    fun checkUpdatesManually(onResult: ((CheckResult) -> Unit)? = null) = checkUpdates(true, onResult)

    fun checkUpdates(forced: Boolean) = checkUpdates(forced, null)

    private fun checkUpdates(forced: Boolean, onResult: ((CheckResult) -> Unit)?) {
        val now = System.currentTimeMillis()
        if (!forced && BuildConfig.UPDATE_URLS.isNotEmpty()) {
            main.removeCallbacks(periodic)
            main.postDelayed(periodic, WAKEUP)
        }
        if (!forced && (!PrefUtils.get(context, Prefs.AUTOMATIC_UPDATES, true) ||
                (PrefUtils.get(context, Prefs.WIFI_ONLY, true) && !NetworkUtils.isWifiConnected(context)))) return
        if (!forced && BuildConfig.GIT_BRANCH.contains("local")) return
        if (!forced && now - lastUpdate < interval) {
            val file = PrefUtils.get(context, UPDATE_FILE, "")
            if (file.isNotEmpty() && File(file).isFile) main.post { listener?.updateAvailable(file) }
            return
        }
        val urls = BuildConfig.UPDATE_URLS.filter { trustedUrl(it) }
        if (urls.isEmpty()) { report(onResult, CheckResult.UNAVAILABLE); return }
        if (!active.compareAndSet(false, true)) { report(onResult, CheckResult.BUSY); return }
        PrefUtils.save(context, LAST_UPDATE_CHECK, now)
        fetch(urls, 0, onResult)
    }

    private fun fetch(urls: List<String>, index: Int, onResult: ((CheckResult) -> Unit)?) {
        if (index >= urls.size) { finish(STATUS_NO_UPDATE, CheckResult.FAILED, onResult); return }
        val request = Request.Builder().url(urls[index]).build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = fetch(urls, index + 1, onResult)
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val body = it.body
                        if (!it.isSuccessful || body == null || !it.request.url.isHttps) throw IOException("Update feed unavailable")
                        val data = mapper.readTree(CatalogJson.read(body))
                        val variant = if (context.packageName.contains("tv")) "tv" else "mobile"
                        val channel = if (BuildConfig.RELEASE_TYPE.lowercase(Locale.ROOT).contains("release")) "release"
                            else BuildConfig.GIT_BRANCH
                        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty().lowercase(Locale.ROOT)
                        val info = data?.path(variant)?.path(channel)?.path(abi)
                        val remote = info?.path("versionCode")?.asInt(-1) ?: -1
                        val checksum = info?.path("checksum")?.asText().orEmpty()
                        val url = info?.path("updateUrl")?.asText().orEmpty()
                        if (remote <= 0) throw IOException("Update feed has no matching build")
                        val replace = remote > version || (!VersionUtils.isUsingCorrectBuild() && remote >= version)
                        if (replace) {
                            if (!trustedUrl(url) || !CHECKSUM.matches(checksum)) throw IOException("Invalid update metadata")
                            download(url, checksum, onResult)
                        } else finish(STATUS_NO_UPDATE, CheckResult.CURRENT, onResult)
                    }
                } catch (error: Exception) {
                    Timber.w(error, "Could not read update feed")
                    fetch(urls, index + 1, onResult)
                }
            }
        })
    }

    private fun download(url: String, checksum: String, onResult: ((CheckResult) -> Unit)?) {
        client.newCall(Request.Builder().url(url).build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Timber.w(e, "Could not download update")
                finish(STATUS_NO_UPDATE, CheckResult.FAILED, onResult)
            }
            override fun onResponse(call: Call, response: Response) {
                var partial: File? = null
                try {
                    val destination = response.use {
                        val body = it.body
                        if (!it.isSuccessful || body == null || !it.request.url.isHttps) throw IOException("Update unavailable")
                        if (body.contentLength() > MAX_APK) throw IOException("Update exceeds size limit")
                        val directory = updateDirectory() ?: throw IOException("Update directory unavailable")
                        val temporary = File(directory, "$APK_NAME.partial")
                        partial = temporary
                        val digest = MessageDigest.getInstance(if (checksum.length == 64) "SHA-256" else "SHA-1")
                        var count = 0L
                        body.byteStream().use { input ->
                            temporary.outputStream().use { output ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    count += read
                                    if (count > MAX_APK) throw IOException("Update exceeds size limit")
                                    digest.update(buffer, 0, read)
                                    output.write(buffer, 0, read)
                                }
                            }
                        }
                        val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
                        if (!actual.equals(checksum, true)) throw IOException("Update checksum mismatch")
                        val file = File(directory, APK_NAME)
                        if (!temporary.renameTo(file)) throw IOException("Could not finalize update")
                        file
                    }
                    val path = destination.absolutePath
                    PrefUtils.save(context, UPDATE_FILE, path)
                    PrefUtils.save(context, SHA_TIME, System.currentTimeMillis())
                    main.post { listener?.updateAvailable(path) }
                    finish(STATUS_GOT_UPDATE, CheckResult.AVAILABLE, onResult)
                } catch (error: Exception) {
                    Timber.w(error, "Could not store verified update")
                    finish(STATUS_NO_UPDATE, CheckResult.FAILED, onResult)
                } finally { partial?.delete() }
            }
        })
    }

    private fun updateDirectory(): File? = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.takeIf {
        it.isDirectory || it.mkdirs()
    }

    private fun finish(status: String, result: CheckResult, onResult: ((CheckResult) -> Unit)?) {
        if (result == CheckResult.CURRENT || result == CheckResult.AVAILABLE) {
            lastUpdate = System.currentTimeMillis()
            PrefUtils.save(context, LAST_UPDATE, lastUpdate)
        }
        active.set(false)
        main.post { setChanged(); notifyObservers(status); onResult?.invoke(result) }
    }

    private fun report(onResult: ((CheckResult) -> Unit)?, result: CheckResult) {
        if (onResult != null) main.post { onResult(result) }
    }

    private fun trustedUrl(value: String): Boolean = value.toHttpUrlOrNull()?.let {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty()
    } == true

    companion object {
        const val ANDROID_PACKAGE = "application/vnd.android.package-archive"
        const val LAST_UPDATE_CHECK = "update_check"
        const val UPDATE_FILE = "update_file"
        const val STATUS_NO_UPDATE = "no_updates"
        const val STATUS_GOT_UPDATE = "got_update"
        private const val LAST_UPDATE = "last_update"
        private const val SHA_TIME = "sha1_update_time"
        private const val APK_NAME = "popcorntime-update.apk"
        private const val MAX_APK = 512L * 1024 * 1024
        private const val HOUR = 60 * 60 * 1000L
        private const val DAY = 24 * HOUR
        private const val WAKEUP = 15 * 60 * 1000L
        private val CHECKSUM = Regex("(?i)[0-9a-f]{40}|[0-9a-f]{64}")
        @JvmField var NOTIFICATION_ID = 0x808C049
    }
}
