// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.beaming

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import butter.droid.base.ButterApplication
import butter.droid.base.R
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.subs.FormatSRT
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.FileUtils
import butter.droid.base.utils.NetworkUtils
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.ThreadUtils
import com.connectsdk.core.ImageInfo
import com.connectsdk.core.MediaInfo
import com.connectsdk.core.SubtitleInfo
import com.connectsdk.device.ConnectableDevice
import com.connectsdk.device.ConnectableDeviceListener
import com.connectsdk.discovery.CapabilityFilter
import com.connectsdk.discovery.DiscoveryManager
import com.connectsdk.discovery.DiscoveryManagerListener
import com.connectsdk.discovery.provider.CastDiscoveryProvider
import com.connectsdk.discovery.provider.SSDPDiscoveryProvider
import com.connectsdk.discovery.provider.ZeroconfDiscoveryProvider
import com.connectsdk.service.AirPlayService
import com.connectsdk.service.CastService
import com.connectsdk.service.DIALService
import com.connectsdk.service.DLNAService
import com.connectsdk.service.DeviceService
import com.connectsdk.service.NetcastTVService
import com.connectsdk.service.RokuService
import com.connectsdk.service.WebOSTVService
import com.connectsdk.service.capability.MediaControl
import com.connectsdk.service.capability.MediaPlayer
import com.connectsdk.service.capability.VolumeControl
import com.connectsdk.service.command.ServiceCommandError
import com.connectsdk.service.sessions.LaunchSession
import com.github.se_bastiaan.torrentstreamserver.TorrentStreamServer
import timber.log.Timber
import java.io.File
import java.lang.ref.WeakReference
import java.net.URI
import java.net.URLConnection
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** Coordinates optional Connect SDK discovery, pairing, and remote playback. */
class BeamManager private constructor(context: Context) : ConnectableDeviceListener, DiscoveryManagerListener {
    fun interface BeamListener { fun updateBeamIcon() }

    private val app = context.applicationContext
    private var ui = WeakReference<Activity>(context as? Activity)
    private val listeners = CopyOnWriteArrayList<BeamListener>()
    private val deviceListeners = CopyOnWriteArrayList<ConnectableDeviceListener>()
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "casting-subtitles").apply { isDaemon = true } }
    private val discovery: DiscoveryManager
    private var device: ConnectableDevice? = null
    private var session: LaunchSession? = null
    private var confirmation: AlertDialog? = null
    private var codeDialog: AlertDialog? = null
    private var connected = false
    var streamInfo: StreamInfo? = null
        private set
    val isConnected get() = connected
    val connectedDevice get() = device
    val mediaControl: MediaControl? get() = device?.getCapability(MediaControl::class.java)
    val volumeControl: VolumeControl? get() = device?.takeIf {
        it.hasCapability(VolumeControl.Volume_Get) && it.hasCapability(VolumeControl.Volume_Subscribe)
    }?.getCapability(VolumeControl::class.java)
    val devices: Map<String, ConnectableDevice> get() = discovery.compatibleDevices
        .filterValues { it != null && it.services.isNotEmpty() }

    init {
        DiscoveryManager.init(ButterApplication.getAppContext())
        discovery = DiscoveryManager.getInstance()
        discovery.registerDeviceService(CastService::class.java, CastDiscoveryProvider::class.java)
        discovery.registerDeviceService(RokuService::class.java, SSDPDiscoveryProvider::class.java)
        discovery.registerDeviceService(DLNAService::class.java, SSDPDiscoveryProvider::class.java)
        discovery.registerDeviceService(NetcastTVService::class.java, SSDPDiscoveryProvider::class.java)
        discovery.registerDeviceService(WebOSTVService::class.java, SSDPDiscoveryProvider::class.java)
        discovery.registerDeviceService(AirPlayService::class.java, ZeroconfDiscoveryProvider::class.java)
        discovery.unregisterDeviceService(DIALService::class.java, SSDPDiscoveryProvider::class.java)
        discovery.setPairingLevel(DiscoveryManager.PairingLevel.ON)
        discovery.setCapabilityFilters(CapabilityFilter(MediaPlayer.Play_Video, MediaControl.Any))
        discovery.addListener(this)
        discovery.start()
    }

    private fun updateUiContext(context: Context) {
        if (context is Activity && !context.isFinishing && !context.isDestroyed) ui = WeakReference(context)
    }

    fun onDestroy() {
        confirmation?.dismiss()
        codeDialog?.dismiss()
        device?.removeListener(this)
        discovery.removeListener(this)
        discovery.stop()
        discovery.onDestroy()
        worker.shutdownNow()
        listeners.clear()
        deviceListeners.clear()
        ui.clear()
        synchronized(Companion) { if (instance === this) instance = null }
    }

    fun hasCastDevices() = devices.isNotEmpty()
    fun addListener(listener: BeamListener?) { if (listener != null && listener !in listeners) listeners.add(listener) }
    fun removeListener(listener: BeamListener?) { listeners.remove(listener) }
    fun addDeviceListener(listener: ConnectableDeviceListener?) {
        if (listener != null && listener !in deviceListeners) deviceListeners.add(listener)
    }
    fun removeDeviceListener(listener: ConnectableDeviceListener?) { deviceListeners.remove(listener) }
    fun addDiscoveryListener(listener: DiscoveryManagerListener) = discovery.addListener(listener)
    fun removeDiscoveryListener(listener: DiscoveryManagerListener) = discovery.removeListener(listener)

    fun connect(target: ConnectableDevice?) {
        if (target === device) return
        device?.let { it.removeListener(this); it.disconnect() }
        connected = false
        session = null
        streamInfo = null
        device = target
        target?.let { it.addListener(this); it.connect() }
        updateIcons()
    }

    fun disconnect() {
        val old = device
        device = null
        connected = false
        session = null
        streamInfo = null
        old?.let { it.removeListener(this); it.disconnect(); deviceListeners.forEach { listener -> listener.onDeviceDisconnected(it) } }
        updateIcons()
    }

    fun stopVideo(): Boolean {
        val current = session
        if (connected) current?.close(null)
        session = null
        streamInfo = null
        return current != null
    }

    @JvmOverloads fun playVideo(info: StreamInfo?, listener: MediaPlayer.LaunchListener? = null) {
        val target = device
        val profile = LibraryStore.activeProfileId(app)
        val location = info?.getVideoLocation()?.takeIf { it.isNotBlank() }
        if (!connected || target == null || info == null || location == null || !LibraryStore.allows(app, info.getMedia(), profile)) {
            listener?.onError(ServiceCommandError.getError(503))
            return
        }
        val url = try {
            val parsed = URI(location)
            if (parsed.scheme !in setOf("http", "https") || parsed.host == null) throw IllegalArgumentException()
            if (location == TorrentStreamServer.getInstance().getCurrentStreamUrl()) {
                val address = NetworkUtils.getLocalIPAddress()
                if (address == "127.0.0.1") throw IllegalArgumentException()
                URI(parsed.scheme, parsed.userInfo, address, parsed.port, parsed.path, parsed.query, parsed.fragment)
            } else parsed
        } catch (_: Exception) {
            listener?.onError(ServiceCommandError.getError(503))
            return
        }
        streamInfo = info
        worker.execute {
            val subtitles = prepareSubtitles(info, target, url)
            ThreadUtils.runOnUiThread {
                if (device !== target || !connected || streamInfo !== info || LibraryStore.activeProfileId(app) != profile ||
                    !LibraryStore.allows(app, info.getMedia(), profile)) {
                    listener?.onError(ServiceCommandError.getError(503))
                    return@runOnUiThread
                }
                val player = target.getCapability(MediaPlayer::class.java)
                if (player == null) {
                    listener?.onError(ServiceCommandError.getError(503))
                    return@runOnUiThread
                }
                val mime = URLConnection.guessContentTypeFromName(url.path) ?: "video/*"
                val media = MediaInfo.Builder(url.toString(), mime).setTitle(info.getTitle() ?: "Video")
                info.getImageUrl()?.takeIf { it.isNotBlank() }?.let { media.setIcon(ImageInfo(it)) }
                if (subtitles != null) {
                    val (subUrl, type) = subtitles
                    media.setSubtitleInfo(SubtitleInfo.Builder(subUrl).apply { info.getSubtitleLanguage()?.let { setLanguage(it) } }
                        .setMimeType(type).build())
                }
                player.playMedia(media.build(), false, object : MediaPlayer.LaunchListener {
                    override fun onSuccess(result: MediaPlayer.MediaLaunchObject) {
                        if (LibraryStore.activeProfileId(app) != profile || streamInfo !== info) {
                            result.launchSession?.close(null)
                            listener?.onError(ServiceCommandError.getError(503))
                            return
                        }
                        session = result.launchSession
                        listener?.onSuccess(result)
                    }
                    override fun onError(error: ServiceCommandError) {
                        Timber.w("Could not launch remote playback: %s", error.message)
                        listener?.onError(error)
                    }
                })
            }
        }
    }

    private fun prepareSubtitles(info: StreamInfo, target: ConnectableDevice, url: URI): Pair<String, String>? {
        val language = info.getSubtitleLanguage()?.takeIf { it != "no-subs" && SAFE_NAME.matches(it) }
        val id = info.getMedia()?.videoId?.takeIf { SAFE_NAME.matches(it) }
        val server = TorrentStreamServer.getInstance()
        if (language == null || id == null) {
            server.setStreamSrtSubtitle(null)
            server.setStreamVttSubtitle(null)
            return null
        }
        return try {
            val dir = SubsProvider.getStorageLocation(app)
            val srt = File(dir, "$id-$language.srt")
            val vtt = File(dir, "$id-$language.vtt")
            if (!vtt.exists() && srt.isFile && srt.length() <= 16L * 1024 * 1024) {
                val parsed = FormatSRT().parseFile(srt.name, FileUtils.getContentsAsString(srt.absolutePath))
                FileUtils.saveStringFile(parsed.toVTT(), vtt)
            }
            server.setStreamSrtSubtitle(srt.takeIf { it.isFile })
            server.setStreamVttSubtitle(vtt.takeIf { it.isFile })
            val type = when {
                target.hasCapability(MediaPlayer.Subtitle_WebVTT) && vtt.isFile -> MediaPlayer.Subtitle_WebVTT to "vtt"
                target.hasCapability(MediaPlayer.Subtitle_SRT) && srt.isFile -> MediaPlayer.Subtitle_SRT to "srt"
                else -> return null
            }
            if (!url.path.substringAfterLast('/').contains('.')) return null
            val path = url.path.substringBeforeLast('.') + "." + type.second
            URI(url.scheme, url.userInfo, url.host, url.port, path, url.query, url.fragment).toString() to type.first
        } catch (error: Exception) {
            Timber.w(error, "Could not prepare remote subtitles")
            null
        }
    }

    private fun updateIcons() { listeners.forEach { it.updateBeamIcon() } }

    override fun onDeviceReady(device: ConnectableDevice) = ThreadUtils.runOnUiThread {
        if (device !== this.device) return@runOnUiThread
        confirmation?.dismiss()
        codeDialog?.dismiss()
        connected = true
        updateIcons()
        deviceListeners.forEach { it.onDeviceReady(device) }
    }

    override fun onDeviceDisconnected(device: ConnectableDevice) = ThreadUtils.runOnUiThread {
        if (device !== this.device) return@runOnUiThread
        connected = false
        session = null
        updateIcons()
        deviceListeners.forEach { it.onDeviceDisconnected(device) }
    }

    override fun onPairingRequired(device: ConnectableDevice, service: DeviceService, pairingType: DeviceService.PairingType) =
        ThreadUtils.runOnUiThread {
            if (device !== this.device) return@runOnUiThread
            val host = ui.get()?.takeUnless { it.isFinishing || it.isDestroyed }
            if (host != null) when (pairingType) {
                DeviceService.PairingType.FIRST_SCREEN -> if (confirmation?.isShowing != true) {
                    confirmation = AlertDialog.Builder(host).setTitle(R.string.pairing_tv).setMessage(R.string.confirm_tv)
                        .setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null).show()
                }
                DeviceService.PairingType.PIN_CODE -> if (codeDialog?.isShowing != true) {
                    val input = EditText(host).apply { inputType = InputType.TYPE_CLASS_NUMBER }
                    codeDialog = AlertDialog.Builder(host).setTitle(R.string.enter_pairing_code).setView(input)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            this.device?.sendPairingKey(input.text.toString().trim())
                            (host.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                                ?.hideSoftInputFromWindow(input.windowToken, 0)
                        }.setNegativeButton(android.R.string.cancel, null).show()
                }
                else -> Unit
            }
            deviceListeners.forEach { it.onPairingRequired(device, service, pairingType) }
        }

    override fun onCapabilityUpdated(device: ConnectableDevice, added: List<String>, removed: List<String>) =
        ThreadUtils.runOnUiThread { deviceListeners.forEach { it.onCapabilityUpdated(device, added, removed) } }
    override fun onConnectionFailed(device: ConnectableDevice, error: ServiceCommandError) =
        ThreadUtils.runOnUiThread {
            Toast.makeText(app, R.string.unknown_error, Toast.LENGTH_SHORT).show()
            deviceListeners.forEach { it.onConnectionFailed(device, error) }
        }
    override fun onDeviceAdded(manager: DiscoveryManager, device: ConnectableDevice) = ThreadUtils.runOnUiThread { updateIcons() }
    override fun onDeviceUpdated(manager: DiscoveryManager, device: ConnectableDevice) = ThreadUtils.runOnUiThread { updateIcons() }
    override fun onDeviceRemoved(manager: DiscoveryManager, device: ConnectableDevice) = ThreadUtils.runOnUiThread {
        if (device === this.device) {
            onDeviceDisconnected(device)
            this.device = null
        }
        updateIcons()
    }
    override fun onDiscoveryFailed(manager: DiscoveryManager, error: ServiceCommandError) {
        Timber.w("Casting discovery failed: %s", error.message)
    }

    companion object {
        private val SAFE_NAME = Regex("[A-Za-z0-9._-]{1,128}")
        private var instance: BeamManager? = null

        /** Stop an existing cast when its owning profile changes. */
        @JvmStatic fun invalidateProfile() = ThreadUtils.runOnUiThread {
            synchronized(Companion) { instance }?.stopVideo()
        }

        @JvmStatic @Synchronized fun getInstance(context: Context): BeamManager =
            (instance ?: BeamManager(context).also { instance = it }).also { it.updateUiContext(context) }
    }
}
