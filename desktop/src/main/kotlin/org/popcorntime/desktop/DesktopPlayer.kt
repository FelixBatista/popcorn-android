package org.popcorntime.desktop

import uk.co.caprica.vlcj.binding.lib.LibC
import uk.co.caprica.vlcj.factory.discovery.strategy.NativeDiscoveryStrategy
import org.popcorntime.shared.PlaybackEngine
import org.popcorntime.shared.PlaybackPhase
import org.popcorntime.shared.PlaybackState
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** All control methods are called on the Swing event dispatch thread. */
class DesktopPlayer : PlaybackEngine {
    val component: EmbeddedMediaPlayerComponent
    private val sessionId = ids.incrementAndGet()
    @Volatile private var phase = PlaybackPhase.PREPARING
    @Volatile private var wantsPlayback = true
    @Volatile private var failure: String? = null
    private var lastPosition = -1L
    private val player: MediaPlayer get() = component.mediaPlayer()

    init {
        configureVlc()
        component = EmbeddedMediaPlayerComponent("--no-video-title-show")
        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun opening(mediaPlayer: MediaPlayer) { phase = PlaybackPhase.PREPARING }
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) {
                if (newCache < 100f) phase = PlaybackPhase.BUFFERING
                else if (wantsPlayback) phase = PlaybackPhase.PLAYING
            }
            override fun playing(mediaPlayer: MediaPlayer) { phase = PlaybackPhase.PLAYING }
            override fun paused(mediaPlayer: MediaPlayer) { phase = PlaybackPhase.PAUSED }
            override fun finished(mediaPlayer: MediaPlayer) { phase = PlaybackPhase.ENDED; wantsPlayback = false }
            override fun error(mediaPlayer: MediaPlayer) { phase = PlaybackPhase.ERROR; failure = "VLC could not play this media" }
        })
    }

    override fun prepare(location: String, positionMs: Long) {
        phase = PlaybackPhase.PREPARING
        failure = null
        lastPosition = -1
        wantsPlayback = true
        val options = if (positionMs > 0) arrayOf(":start-time=" + (positionMs / 1000.0)) else emptyArray()
        check(player.media().prepare(location, *options)) { "VLC rejected this media" }
    }

    override fun play() { wantsPlayback = true; player.controls().play() }
    override fun pause() { wantsPlayback = false; player.controls().setPause(true) }
    override fun seek(positionMs: Long) {
        phase = PlaybackPhase.SEEKING
        player.controls().setTime(positionMs.coerceAtLeast(0))
    }

    override fun state(): PlaybackState {
        val status = player.status()
        val duration = status.length().takeIf { it > 0 }
        val position = status.time().coerceAtLeast(0)
        // VLC may report a late buffering event after playback has already resumed.
        if (wantsPlayback && position > lastPosition && position > 0 &&
            phase in setOf(PlaybackPhase.PREPARING, PlaybackPhase.BUFFERING, PlaybackPhase.SEEKING)) {
            phase = PlaybackPhase.PLAYING
        }
        if (!wantsPlayback && phase !in setOf(PlaybackPhase.ENDED, PlaybackPhase.ERROR)) phase = PlaybackPhase.PAUSED
        lastPosition = position
        return PlaybackState(sessionId, phase, position, duration, wantsPlayback, failure)
    }

    fun audioTracks(): List<Pair<Int, String>> = player.audio().trackDescriptions().orEmpty().map { it.id() to it.description() }
    fun subtitleTracks(): List<Pair<Int, String>> = player.subpictures().trackDescriptions().orEmpty().map { it.id() to it.description() }
    fun audioTrack(id: Int) { player.audio().setTrack(id) }
    fun subtitleTrack(id: Int) { player.subpictures().setTrack(id) }
    fun subtitleFile(file: File): Boolean = player.subpictures().setSubTitleFile(file)
    override fun close() { component.release() }

    companion object {
        private val ids = AtomicLong()
        @Synchronized private fun configureVlc() {
            val resources = System.getProperty("compose.application.resources.dir")?.let(::File)
            val bundled = resources?.resolve("vlc")
            if (bundled?.resolve("libvlc.dll")?.isFile == true) {
                check(NativeDiscovery(object : NativeDiscoveryStrategy {
                    override fun supported() = true
                    override fun discover() = bundled.absolutePath
                    override fun onFound(path: String): Boolean {
                        System.load(File(path, "libvlccore.dll").absolutePath)
                        return true
                    }
                    override fun onSetPluginPath(path: String): Boolean =
                        LibC.INSTANCE._putenv("VLC_PLUGIN_PATH=" + File(path, "plugins").absolutePath) == 0
                }).discover()) { "Bundled VLC runtime could not be loaded" }
            } else {
                check(NativeDiscovery().discover()) { "VLC runtime missing. Install VLC 3.x to play video." }
            }
        }
    }
}
