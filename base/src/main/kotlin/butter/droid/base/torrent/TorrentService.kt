// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.torrent

import butter.droid.base.utils.LibraryStore
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.SmartDownloads
import org.popcorntime.shared.SmartDownloadDecision
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.AtomicFile
import androidx.core.app.NotificationCompat
import butter.droid.base.BuildConfig
import butter.droid.base.ButterApplication
import butter.droid.base.Constants
import butter.droid.base.R
import butter.droid.base.activities.TorrentActivity
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.utils.FileUtils
import butter.droid.base.utils.NetworkUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StorageUtils
import butter.droid.base.utils.StreamCache
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstream.TorrentOptions
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener
import com.github.se_bastiaan.torrentstreamserver.TorrentStreamServer
import com.sjl.foreground.Foreground
import org.json.JSONArray
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.net.Inet6Address
import java.text.DecimalFormat
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/** Owns the Android torrent session, foreground notification, and persistent download queue. */
open class TorrentService : Service(), TorrentServerListener, SharedPreferences.OnSharedPreferenceChangeListener {
    fun interface DownloadListener {
        fun onDownloadsChanged()
    }

    inner class ServiceBinder : Binder() {
        fun getService(): TorrentService = this@TorrentService
    }

    private lateinit var server: TorrentStreamServer
    private var currentTorrent: Torrent? = null
    private var currentStreamUrl: String? = null
    private var streamStatus: StreamStatus? = null
    private val downloads = mutableListOf<DownloadItem>()
    private val downloadListeners = mutableListOf<DownloadListener>()
    private val listeners = CopyOnWriteArrayList<TorrentServerListener>()
    private val main = Handler(Looper.getMainLooper())
    private var activeDownload: DownloadItem? = null
    private var managedPlaybackId: String? = null
    private var streamProfile: String? = null
    private var externalPlayerIntent: Intent? = null
    private var lastProgress = -1f
    private var lastPersistAt = 0L
    private var inForeground = false
    private var ready = false
    private var stopped = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var currentActivityClass: Class<*>? = null
    private var stateFile: File? = null
    private var streamCache: File? = null
    private var lastStorageCleanupAt: Long? = null
    private var foregroundBinding: Foreground.Binding? = null
    private val binder = ServiceBinder()

    private var networkCallbackRegistered = false
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshNetwork()
        override fun onLost(network: Network) = refreshNetwork()
        override fun onLinkPropertiesChanged(network: Network, properties: android.net.LinkProperties) = refreshNetwork()
    }

    private fun refreshNetwork() {
        main.post {
            if (instance !== this || !::server.isInitialized) return@post
            val interfaces = listenInterfaces()
            if (interfaces != server.getOptions().listenInterfaces) {
                server.setTorrentOptions(server.getOptions().toBuilder().listenInterfaces(interfaces).build())
            }
            refreshDownloadPolicy()
        }
    }

    private val foregroundListener = object : Foreground.Listener {
        override fun onBecameForeground() {
            if (!server.isStreaming()) server.resumeSession() else stopServiceNotification()
        }

        override fun onBecameBackground() {
            if (!server.isStreaming()) server.pauseSession() else {
                inForeground = true
                showDownloadNotification()
            }
        }
    }

    private val updateNotification = object : Runnable {
        override fun run() {
            if (inForeground) showDownloadNotification() else stopServiceNotification()
        }
    }
    private var notificationScheduled = false

    override fun onCreate() {
        super.onCreate()
        ensureForeground()
        instance = this
        stateFile = File(filesDir, "download-queue.json")
        loadDownloads()
        foregroundBinding = Foreground.get().addListener(foregroundListener)
        server = TorrentStreamServer.getInstance().apply {
            setServerHost("0.0.0.0")
            setServerPort(Constants.SERVER_PORT)
            setTorrentOptions(torrentOptions())
            startTorrentStream()
        }
        PrefUtils.getPrefs(this).registerOnSharedPreferenceChangeListener(this)
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) connectivity?.registerDefaultNetworkCallback(networkCallback)
            else connectivity?.registerNetworkCallback(NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), networkCallback)
            networkCallbackRegistered = connectivity != null
        } catch (error: RuntimeException) { Timber.w(error, "Could not register network callback") }
        startNextDownload()
    }

    private fun ensureForeground() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_logo)
            .setContentTitle(getString(R.string.app_name) + " - " + getString(R.string.running))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    override fun onTimeout(startId: Int, foregroundServiceType: Int) = stopSelf()

    override fun onDestroy() {
        Timber.d("onDestroy")
        PrefUtils.getPrefs(this).unregisterOnSharedPreferenceChangeListener(this)
        activeDownload?.takeIf { it.getStatus() == DownloadItem.DOWNLOADING }?.let {
            it.setStatus(DownloadItem.QUEUED)
            persistDownloads()
        }
        if (networkCallbackRegistered) {
            try { (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.unregisterNetworkCallback(networkCallback) }
            catch (_: RuntimeException) { }
            networkCallbackRegistered = false
        }
        foregroundBinding?.unbind()
        foregroundBinding = null
        stopCurrentTorrent()
        server.stopTorrentStream()
        main.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForeground()
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder {
        if (inForeground) stopServiceNotification()
        return binder
    }

    override fun onRebind(intent: Intent) {
        super.onRebind(intent)
        if (inForeground) stopServiceNotification()
    }

    override fun onSharedPreferenceChanged(preferences: SharedPreferences?, key: String?) {
        if (!::server.isInitialized) return
        when (key) {
            Prefs.LIBTORRENT_CONNECTION_LIMIT, Prefs.LIBTORRENT_DOWNLOAD_LIMIT, Prefs.LIBTORRENT_UPLOAD_LIMIT -> {
                val options = server.getOptions().toBuilder()
                    .maxConnections(PrefUtils.get(this, Prefs.LIBTORRENT_CONNECTION_LIMIT, 200))
                    .maxDownloadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_DOWNLOAD_LIMIT, 0))
                    .maxUploadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_UPLOAD_LIMIT, 0))
                    .build()
                server.setTorrentOptions(options)
            }
            Prefs.WIFI_ONLY, SmartDownloads.ENABLED, SmartDownloads.ALLOW_METERED, SmartDownloads.QUOTA_GIB -> refreshDownloadPolicy()
        }
    }

    private fun torrentOptions(directory: File = StorageUtils.getDownloadDirectory(this)): TorrentOptions =
        TorrentOptions.Builder()
            .saveLocation(directory)
            .listenInterfaces(listenInterfaces())
            .removeFilesAfterStop(false)
            .maxConnections(PrefUtils.get(this, Prefs.LIBTORRENT_CONNECTION_LIMIT, 200))
            .maxDownloadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_DOWNLOAD_LIMIT, 0))
            .maxUploadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_UPLOAD_LIMIT, 0))
            .build()

    /** Android restricts native interface enumeration. Use the active network's addresses. */
    private fun listenInterfaces(): String? {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val network = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) connectivity.activeNetwork
        else connectivity.allNetworks.firstOrNull { connectivity.getNetworkInfo(it)?.isConnected == true }
        if (network == null) return null
        val addresses = connectivity.getLinkProperties(network)?.linkAddresses.orEmpty()
            .map { it.address }
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isAnyLocalAddress && !it.isMulticastAddress }
            .map { if (it is Inet6Address) "[${it.hostAddress?.substringBefore('%')}]:0" else "${it.hostAddress}:0" }
            .distinct().sorted()
        return addresses.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    /** Isolate new queue items so deleting one never removes a sibling's files. */
    private fun downloadDirectory(item: DownloadItem): File {
        val root = StorageUtils.getDownloadDirectory(this)
        val stored = item.getStorageDirectory()
        if (stored.isEmpty()) {
            val name = "queue-" + java.lang.Long.toHexString(item.getCreatedAt()) +
                "-" + Integer.toHexString(item.getId().hashCode())
            val directory = File(root, name)
            try {
                if (directory.canonicalFile.parentFile == root.canonicalFile) {
                    item.setStorageDirectory(directory.absolutePath)
                    if (!directory.isDirectory) directory.mkdirs()
                    return directory
                }
            } catch (error: IOException) {
                Timber.e(error, "Could not prepare isolated download directory")
            }
            return root
        }
        try {
            val directory = File(stored).canonicalFile
            if (directory.parentFile == root.canonicalFile && directory.name.startsWith("queue-")) {
                if (!directory.isDirectory) directory.mkdirs()
                return directory
            }
        } catch (error: IOException) {
            Timber.e(error, "Invalid persisted download directory")
        }
        return root
    }

    private fun downloadAllowed() = !PrefUtils.get(this, Prefs.WIFI_ONLY, true) ||
        NetworkUtils.isWifiConnected(this) || NetworkUtils.isEthernetConnected(this)

    fun getDownloads(): List<DownloadItem> {
        val profile = LibraryStore.activeProfileId(this)
        return downloads.filter { it.getProfileId() == profile && downloadAllowedForProfile(it, profile) }
    }

    private fun downloadAllowedForProfile(item: DownloadItem, profile: String): Boolean =
        item.isAuthorizedFor(this, profile)
    fun getDownload(id: String): DownloadItem? = downloads.firstOrNull { it.getId() == id }

    fun addDownloadListener(listener: DownloadListener?) {
        if (listener != null && listener !in downloadListeners) downloadListeners.add(listener)
    }

    fun removeDownloadListener(listener: DownloadListener?) {
        downloadListeners.remove(listener)
    }

    fun enqueueDownload(item: DownloadItem?) {
        if (item == null) return
        val profile = LibraryStore.activeProfileId(this)
        item.assignProfile(profile)
        if (!downloadAllowedForProfile(item, profile)) return
        val existing = getDownload(item.getId())
        when {
            existing == null -> downloads.add(item)
            existing.getStatus() == DownloadItem.ERROR -> {
                existing.setStatus(DownloadItem.QUEUED)
                existing.setError("")
            }
            else -> {
                notifyDownloadListeners()
                return
            }
        }
        persistDownloads()
        notifyDownloadListeners()
        val active = activeDownload
        if (active?.isAutomatic() == true && managedPlaybackId == null && active !== item) {
            active.setStatus(DownloadItem.QUEUED)
            activeDownload = null
            stopCurrentTorrent()
        }
        startNextDownload()
    }

    private fun refreshDownloadPolicy() {
        val profile = LibraryStore.activeProfileId(this)
        if (streamProfile != null && streamProfile != profile) {
            activeDownload?.let { if (it.getStatus() == DownloadItem.DOWNLOADING) it.setStatus(DownloadItem.QUEUED) }
            activeDownload = null
            managedPlaybackId = null
            stopCurrentTorrent()
            persistDownloads()
            notifyDownloadListeners()
        }
        val item = activeDownload
        if (item != null && managedPlaybackId == null) {
            val allowed = downloadAllowed() && downloadAllowedForProfile(item, profile) &&
                (!item.isAutomatic() || SmartDownloads.decision(this, item, profile, downloads) == SmartDownloadDecision.QUEUE)
            if (!allowed) {
                item.setStatus(DownloadItem.QUEUED)
                activeDownload = null
                stopCurrentTorrent()
                persistDownloads()
                notifyDownloadListeners()
            }
        }
        startNextDownload()
    }

    /** Automatic requests are admitted only for the active, authorized profile. */
    fun enqueueSmartDownload(item: DownloadItem, profileId: String, show: Show, episode: Episode): Boolean {
        if (item.getVideoId().isNullOrBlank() || item.getVideoId() != episode.videoId ||
            episode.imdbId.isNullOrBlank() || episode.imdbId !in setOf(show.imdbId, show.videoId)) return false
        if (!LibraryStore.allowsEpisode(this, show, episode, profileId)) return false
        item.setShowForAuthorization(show)
        item.assignProfile(profileId, automatic = true)
        if (!downloadAllowedForProfile(item, profileId)) return false
        if (SmartDownloads.decision(this, item, profileId, downloads) != SmartDownloadDecision.QUEUE) return false
        downloads.add(item)
        persistDownloads()
        notifyDownloadListeners()
        startNextDownload()
        return true
    }

    fun pauseDownload(id: String) {
        val item = getDownload(id) ?: return
        if (!downloadAllowedForProfile(item, LibraryStore.activeProfileId(this))) return
        if (item.getStatus() == DownloadItem.QUEUED) {
            item.setStatus(DownloadItem.PAUSED)
            persistDownloads()
            notifyDownloadListeners()
            return
        }
        if (item.getStatus() != DownloadItem.DOWNLOADING) return
        val active = activeDownload === item
        item.setStatus(DownloadItem.PAUSED)
        if (active) {
            activeDownload = null
            managedPlaybackId = null
            stopCurrentTorrent()
        }
        persistDownloads()
        notifyDownloadListeners()
        if (active) startNextDownload()
    }

    fun resumeDownload(id: String) {
        val item = getDownload(id) ?: return
        if (!downloadAllowedForProfile(item, LibraryStore.activeProfileId(this))) return
        if (item.getStatus() != DownloadItem.PAUSED && item.getStatus() != DownloadItem.ERROR) return
        item.setStatus(DownloadItem.QUEUED)
        item.setError("")
        persistDownloads()
        notifyDownloadListeners()
        val torrent = currentTorrent
        if (activeDownload === item && torrent != null) {
            item.setStatus(DownloadItem.DOWNLOADING)
            torrent.resume()
            persistDownloads()
            notifyDownloadListeners()
        } else startNextDownload()
    }

    fun cancelDownload(id: String) {
        val item = getDownload(id) ?: return
        if (!downloadAllowedForProfile(item, LibraryStore.activeProfileId(this))) return
        val active = activeDownload === item
        if (active) {
            managedPlaybackId = null
            activeDownload = null
            stopCurrentTorrent()
        }
        downloads.remove(item)
        deleteDownloadFiles(item)
        persistDownloads()
        notifyDownloadListeners()
        if (active) startNextDownload()
    }

    /** Delete only an isolated queue directory or the exact legacy file. */
    private fun deleteDownloadFiles(item: DownloadItem) {
        try {
            val root = StorageUtils.getDownloadDirectory(this).canonicalFile
            val stored = item.getStorageDirectory()
            if (stored.isNotEmpty()) {
                val directory = File(stored).canonicalFile
                if (directory.parentFile == root && directory.name.startsWith("queue-")) {
                    FileUtils.recursiveDelete(directory)
                    return
                }
            }
            val path = item.getFilePath()
            if (path.isEmpty()) return
            val video = File(path).canonicalFile
            if (video.parentFile != root && !video.path.startsWith(root.path + File.separator)) {
                Timber.w("Refusing to delete download outside managed storage: %s", video)
                return
            }
            if (video.isFile && !video.delete()) Timber.w("Could not delete selected download file: %s", video)
        } catch (error: IOException) {
            Timber.e(error, "Could not remove download files")
        }
    }

    fun isManagedDownload(torrentUrl: String?, torrentFile: String?) =
        downloads.any { it.getTorrentUrl() == torrentUrl && it.getTorrentFile() == torrentFile }

    fun isManagedPlayback(torrentUrl: String?, torrentFile: String?): Boolean {
        val item = managedPlaybackId?.let(::getDownload) ?: return false
        return item.getTorrentUrl() == torrentUrl && item.getTorrentFile() == torrentFile
    }

    fun claimDownloadForPlayback(id: String): Boolean {
        val item = getDownload(id) ?: return false
        if (!downloadAllowedForProfile(item, LibraryStore.activeProfileId(this))) return false
        if (item.getStatus() == DownloadItem.COMPLETED && item.isFinishedFileAvailable()) return true
        if (item.getStatus() == DownloadItem.PAUSED) resumeDownload(id) else startNextDownload()
        if (item === activeDownload) {
            managedPlaybackId = id
            return true
        }
        return false
    }

    fun releaseManagedPlayback(id: String) {
        if (id != managedPlaybackId) return
        managedPlaybackId = null
        val item = activeDownload
        if (item != null && id == item.getId() && item.getStatus() == DownloadItem.COMPLETED) {
            activeDownload = null
            stopCurrentTorrent()
            startNextDownload()
        }
    }

    fun releaseManagedPlayback(torrentUrl: String?, torrentFile: String?) {
        downloads.firstOrNull { it.getTorrentUrl() == torrentUrl && it.getTorrentFile() == torrentFile }
            ?.let { releaseManagedPlayback(it.getId()) }
    }

    private fun startNextDownload() {
        if (activeDownload != null || !::server.isInitialized || server.isStreaming() || !downloadAllowed()) return
        val profile = LibraryStore.activeProfileId(this)
        val eligible = downloads.filter {
            it.getStatus() == DownloadItem.QUEUED && downloadAllowedForProfile(it, profile) &&
                (!it.isAutomatic() || SmartDownloads.decision(this, it, profile, downloads) == SmartDownloadDecision.QUEUE)
        }
        val item = eligible.firstOrNull { !it.isAutomatic() } ?: eligible.firstOrNull() ?: return
        downloadDirectory(item)
        activeDownload = item
        lastProgress = -1f
        lastPersistAt = 0L
        item.setStatus(DownloadItem.DOWNLOADING)
        item.setError("")
        persistDownloads()
        notifyDownloadListeners()
        streamTorrent(item.getTorrentUrl().orEmpty(), item.getTorrentFile().orEmpty())
        if (Foreground.get().isBackground()) {
            inForeground = true
            showDownloadNotification()
        }
    }

    private fun loadDownloads() {
        val file = stateFile?.takeIf { it.isFile } ?: return
        try {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            for (index in 0 until array.length()) {
                val item = DownloadItem.fromJson(array.getJSONObject(index))
                item.assignProfile(LibraryStore.DEFAULT_PROFILE)
                if (item.getStatus() == DownloadItem.DOWNLOADING) {
                    item.setStatus(DownloadItem.QUEUED)
                } else if (item.getStatus() == DownloadItem.COMPLETED && !item.isFinishedFileAvailable()) {
                    item.setStatus(DownloadItem.ERROR)
                    item.setError(getString(R.string.download_file_missing))
                }
                downloads.add(item)
            }
        } catch (error: Exception) {
            Timber.e(error, "Could not load download queue")
        }
    }

    private fun persistDownloads(asynchronous: Boolean = false) {
        val destination = stateFile ?: return
        val array = JSONArray()
        downloads.forEach { array.put(it.toJson()) }
        val data = array.toString().toByteArray(Charsets.UTF_8)
        val revision = stateRevision.incrementAndGet()
        if (asynchronous) stateStorage.execute { writeDownloadState(destination, data, revision) }
        else writeDownloadState(destination, data, revision)
    }

    private fun notifyDownloadListeners() {
        downloadListeners.toList().forEach { listener -> main.post { listener.onDownloadsChanged() } }
    }

    fun setCurrentActivity(activity: TorrentActivity) {
        currentActivityClass = activity.javaClass
        if (inForeground) {
            stopServiceNotification()
            showDownloadNotification()
        }
    }

    fun setExternalPlayerIntent(intent: Intent?) {
        externalPlayerIntent = intent?.let(::Intent)
        if (inForeground) showDownloadNotification()
    }

    fun clearExternalPlayerIntent() = setExternalPlayerIntent(null)

    fun showDownloadNotification() {
        if (Foreground.get().isForeground()) return
        val notificationIntent = when {
            externalPlayerIntent != null -> Intent(externalPlayerIntent).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
            )
            currentActivityClass != null -> Intent(this, currentActivityClass).setFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            else -> packageManager.getLaunchIntentForPackage(packageName)?.setFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ) ?: return
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val resumeIntent = PendingIntent.getActivity(this, 0, notificationIntent, flags)
        val stopIntent = Intent(this, TorrentBroadcastReceiver::class.java).setAction(TorrentBroadcastReceiver.STOP)
        val pendingStop = PendingIntent.getBroadcast(this, TorrentBroadcastReceiver.REQUEST_CODE, stopIntent, flags)
        val stopAction = NotificationCompat.Action.Builder(R.drawable.abc_ic_clear_material, getString(R.string.stop), pendingStop).build()
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_logo)
            .setContentTitle(getString(R.string.app_name) + " - " + getString(R.string.running))
            .setContentText(getString(R.string.tap_to_resume))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(resumeIntent)
            .addAction(stopAction)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        val status = streamStatus
        if (externalPlayerIntent != null) {
            builder.addAction(NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_play, getString(R.string.resume), resumeIntent,
            ).build())
        } else if (status != null && ready) {
            val format = DecimalFormat("#############0.00")
            val speed = if (status.downloadSpeed / 1024 < 1000)
                format.format(status.downloadSpeed / 1024.0) + " KB/s"
            else format.format(status.downloadSpeed / (1024.0 * 1024.0)) + " MB/s"
            builder.setContentText(format.format(status.progress) + "%, ↓" + speed)
        }
        val notification = builder.build()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
        startForeground(NOTIFICATION_ID, notification)
        if (!notificationScheduled) {
            notificationScheduled = true
            main.postDelayed(updateNotification, 5000)
        } else {
            main.removeCallbacks(updateNotification)
            main.postDelayed(updateNotification, 5000)
        }
    }

    private fun stopServiceNotification() {
        inForeground = false
        streamStatus = null
        stopForeground(true)
        main.removeCallbacks(updateNotification)
        notificationScheduled = false
    }

    fun streamTorrent(torrentUrl: String, torrentFile: String) {
        stopped = false
        if (server.isStreaming()) return
        streamProfile = LibraryStore.activeProfileId(this)
        wakeLock?.takeIf { it.isHeld }?.release()
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PCT:TorrentService_WakeLock").also { it.acquire() }
        val directory = if (activeDownload == null) {
            try {
                val reuse = if (PrefUtils.get(this, Prefs.REMOVE_CACHE, true)) null else torrentUrl
                StreamCache.acquire(File(ButterApplication.getStreamDir()), reuse).also { streamCache = it }
            } catch (error: IOException) {
                streamProfile = null
                wakeLock?.takeIf { it.isHeld }?.release()
                wakeLock = null
                listeners.forEach { it.onStreamError(null, error) }
                return
            }
        } else null
        val options = activeDownload?.let { torrentOptions(downloadDirectory(it)) } ?: TorrentOptions.Builder()
            .saveLocation(checkNotNull(directory))
            .listenInterfaces(listenInterfaces())
            .removeFilesAfterStop(false)
            .maxConnections(PrefUtils.get(this, Prefs.LIBTORRENT_CONNECTION_LIMIT, 200))
            .maxDownloadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_DOWNLOAD_LIMIT, 0))
            .maxUploadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_UPLOAD_LIMIT, 0))
            .build()
        server.setTorrentOptions(options)
        ready = false
        server.addListener(this)
        try {
            server.startStream(torrentUrl, torrentFile)
        } catch (error: Exception) {
            Timber.e(error, "Torrent error")
            activeDownload?.let {
                it.setStatus(DownloadItem.ERROR)
                it.setError(error.message ?: getString(R.string.unknown_error))
                activeDownload = null
                persistDownloads()
                notifyDownloadListeners()
            }
            stopCurrentTorrent()
            listeners.toList().forEach { it.onStreamError(null, error) }
            startNextDownload()
        }
    }

    private fun stopCurrentTorrent() {
        stopped = true
        streamProfile = null
        server.removeListener(this)
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        if (inForeground || notificationScheduled) stopServiceNotification()
        server.stopStream()
        StreamCache.release(streamCache, PrefUtils.get(this, Prefs.REMOVE_CACHE, true))
        streamCache = null
        ready = false
        currentTorrent = null
        currentStreamUrl = null
        streamStatus = null
        externalPlayerIntent = null
    }

    fun stopStreaming() {
        if (activeDownload == null) stopCurrentTorrent()
    }

    fun stopEphemeralStreaming() = stopStreaming()

    /** Source changes share the native torrent server with managed downloads. */
    fun canSwitchPlaybackSource() = activeDownload == null && managedPlaybackId == null
    /** Keep the existing download and ask the native session to reconnect. */
    fun retryStreaming() {
        server.resumeSession()
        try {
            server.getCurrentTorrent()?.torrentHandle?.forceReannounce(0, -1,
                org.libtorrent4j.TorrentHandle.IGNORE_MIN_INTERVAL)
        }
        catch (error: RuntimeException) { Timber.w(error, "Could not reannounce stream") }
    }
    fun isStreaming() = server.isStreaming()
    fun isReady() = ready
    fun checkStopped(): Boolean = stopped.also { stopped = false }
    fun addListener(listener: TorrentServerListener) { listeners.addIfAbsent(listener) }
    fun removeListener(listener: TorrentServerListener) { listeners.remove(listener) }
    fun getCurrentTorrent() = currentTorrent
    fun getCurrentTorrentUrl() = server.getCurrentTorrentUrl()
    fun getCurrentStreamUrl() = currentStreamUrl

    override fun onStreamPrepared(torrent: Torrent) {
        if (BuildConfig.DEBUG) {
            main.postDelayed({
                try {
                    val handle = torrent.torrentHandle
                    val status = handle.status()
                    val session = com.github.se_bastiaan.torrentstream.TorrentStream.getInstance().getSessionManager()
                    Timber.d("Session paused=%s interfaces=%s endpoints=%s alertError=%s", session?.isPaused,
                        session?.listenInterfaces(), session?.listenEndpoints(), session?.lastAlertError())
                    Timber.d(
                        "Torrent state=%s peers=%d trackers=%d error=%s announcing=%s paused=%s flags=%d endpoints=%s",
                        status.state(), status.numPeers(), handle.trackers().size,
                        status.errorCode().isError, status.announcingToTrackers(),
                        status.flags().and_(org.libtorrent4j.TorrentFlags.PAUSED).non_zero(), status.flags().to_int(),
                        handle.trackers().flatMap { it.endpoints() }.map { endpoint ->
                            val info = endpoint.infohashV1()
                            "enabled=${endpoint.enabled()},working=${info.isWorking},fails=${info.fails()},message=${info.message()}"
                        },
                    )
                } catch (error: RuntimeException) {
                    Timber.d(error, "Torrent status unavailable")
                }
            }, 5000)
        }
        currentTorrent = torrent
        activeDownload?.let {
            it.setFilePath(torrent.videoFile.absolutePath)
            persistDownloads()
            notifyDownloadListeners()
            if (it.getStatus() == DownloadItem.PAUSED) torrent.pause()
        }
        listeners.forEach { it.onStreamPrepared(torrent) }
    }

    override fun onStreamStarted(torrent: Torrent) {
        listeners.forEach { it.onStreamStarted(torrent) }
    }

    override fun onStreamError(torrent: Torrent?, error: Exception) {
        Timber.e(error, "Torrent error")
        val item = activeDownload
        if (item != null) {
            item.setStatus(DownloadItem.ERROR)
            item.setError(error.message ?: getString(R.string.unknown_error))
            persistDownloads()
            notifyDownloadListeners()
            activeDownload = null
            stopCurrentTorrent()
            startNextDownload()
        } else stopCurrentTorrent()
        listeners.toList().forEach { it.onStreamError(torrent, error) }
    }

    override fun onStreamReady(torrent: Torrent) {
        currentTorrent = torrent
        listeners.forEach { it.onStreamReady(torrent) }
    }

    override fun onStreamProgress(torrent: Torrent, status: StreamStatus) {
        if (status.storageSuspended) {
            val now = SystemClock.elapsedRealtime()
            val last = lastStorageCleanupAt
            if (last == null || now - last >= 30_000) {
                lastStorageCleanupAt = now
                StreamCache.reclaim(File(ButterApplication.getStreamDir()), onlyIfLow = true,
                    volume = File(torrent.torrentHandle.savePath()))
            }
        } else {
            lastStorageCleanupAt = null
        }
        var completedDownload = false
        val item = activeDownload
        if (item != null) {
            val profile = LibraryStore.activeProfileId(this)
            val permitted = downloadAllowedForProfile(item, profile) &&
                (!item.isAutomatic() || SmartDownloads.decision(this, item, profile, downloads) == SmartDownloadDecision.QUEUE)
            if (!permitted) {
                item.setStatus(DownloadItem.QUEUED)
                activeDownload = null
                managedPlaybackId = null
                stopCurrentTorrent()
                persistDownloads()
                notifyDownloadListeners()
                startNextDownload()
                return
            }
            item.setProgress(status.progress)
            item.setSeeds(status.seeds)
            item.setSpeed(status.downloadSpeed)
            if (item.getFilePath().isEmpty()) item.setFilePath(torrent.videoFile.absolutePath)
            val completed = torrent.torrentHandle.status().isFinished && item.getStatus() != DownloadItem.COMPLETED
            completedDownload = completed
            val now = System.currentTimeMillis()
            val changed = completed || lastProgress < 0f || abs(status.progress - lastProgress) >= 0.25f ||
                now - lastPersistAt >= 2000L
            if (completed) {
                item.setProgress(100f)
                item.setStatus(DownloadItem.COMPLETED)
            }
            if (changed) {
                lastProgress = status.progress
                lastPersistAt = now
                persistDownloads(!completed)
                notifyDownloadListeners()
            }
            if (completed && managedPlaybackId == null) {
                activeDownload = null
                streamStatus = null
                stopCurrentTorrent()
                startNextDownload()
            }
        }
        listeners.forEach { it.onStreamProgress(torrent, status) }
        if (inForeground && !completedDownload) streamStatus = status
    }

    override fun onStreamStopped() {
        listeners.forEach { it.onStreamStopped() }
        if (activeDownload == null) startNextDownload()
    }

    override fun onServerReady(url: String) {
        ready = true
        currentStreamUrl = url
        listeners.forEach { it.onServerReady(url) }
    }

    companion object {
        private const val NOTIFICATION_ID = 3423423
        private const val CHANNEL_ID = "torrent_service"
        private const val CHANNEL_NAME = "Torrent Service"
        private val stateLock = Any()
        private val stateRevision = AtomicLong()
        private val stateStorage = Executors.newSingleThreadExecutor()
        private var instance: TorrentService? = null

        private fun writeDownloadState(destination: File, data: ByteArray, revision: Long) {
            synchronized(stateLock) {
                if (revision != stateRevision.get()) return
                val file = AtomicFile(destination)
                var output: java.io.FileOutputStream? = null
                try {
                    output = file.startWrite()
                    output.write(data)
                    output.flush()
                    file.finishWrite(output)
                } catch (error: IOException) {
                    output?.let(file::failWrite)
                    Timber.e(error, "Could not save download queue")
                }
            }
        }

        /** Read the authorized queue without starting the torrent engine. Call on the main thread. */
        @JvmStatic fun downloadSnapshot(context: Context): List<DownloadItem> {
            instance?.let { return it.getDownloads() }
            val profile = LibraryStore.activeProfileId(context)
            val file = File(context.filesDir, "download-queue.json")
            val items = synchronized(stateLock) {
                try {
                    val text = AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val array = JSONArray(text)
                    buildList {
                        for (index in 0 until array.length()) {
                            val item = DownloadItem.fromJson(array.getJSONObject(index))
                            item.assignProfile(LibraryStore.DEFAULT_PROFILE)
                            add(item)
                        }
                    }
                } catch (_: IOException) {
                    emptyList()
                } catch (error: Exception) {
                    Timber.w(error, "Could not read download queue")
                    emptyList()
                }
            }
            return items.filter { it.isAuthorizedFor(context, profile) }
        }

        /** Recheck a running queue after a profile change. Safe when the service is stopped. */
        @JvmStatic fun refreshDownloadsForProfile() {
            val service = instance ?: return
            service.main.post { if (instance === service) service.refreshDownloadPolicy() }
        }

        @JvmStatic fun bindHere(context: Context, connection: ServiceConnection) {
            start(context)
            context.bindService(Intent(context, TorrentService::class.java), connection, Context.BIND_AUTO_CREATE)
        }

        @JvmStatic fun start(context: Context) {
            val intent = Intent(context, TorrentService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        @JvmStatic fun stop() {
            val service = instance ?: return
            val item = service.activeDownload
            if (item != null) service.cancelDownload(item.getId()) else service.stopStreaming()
        }
    }
}
