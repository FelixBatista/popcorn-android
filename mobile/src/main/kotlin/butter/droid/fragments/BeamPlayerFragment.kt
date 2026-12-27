// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.fragments

import android.content.Intent
import android.graphics.PorterDuff
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import butter.droid.R
import butter.droid.activities.BeamPlayerActivity
import butter.droid.activities.VideoPlayerActivity
import butter.droid.base.beaming.BeamDeviceListener
import butter.droid.base.beaming.BeamManager
import butter.droid.base.beaming.BeamPlayerNotificationService
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.ThreadUtils
import butter.droid.fragments.dialog.LoadingBeamingDialogFragment
import butter.droid.fragments.dialog.OptionDialogFragment
import butter.droid.widget.ButterSeekBar
import com.connectsdk.device.ConnectableDevice
import com.connectsdk.service.capability.MediaControl
import com.connectsdk.service.capability.MediaPlayer
import com.connectsdk.service.capability.VolumeControl
import com.connectsdk.service.capability.listeners.ResponseListener
import com.connectsdk.service.command.ServiceCommandError
import com.connectsdk.service.command.ServiceSubscription
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener
import com.google.android.material.snackbar.Snackbar
import com.sothree.slidinguppanel.SlidingUpPanelLayout
import com.squareup.picasso.Picasso

/** Controls a remote player and limits seek requests to available torrent data. */
class BeamPlayerFragment : Fragment(), TorrentServerListener {
    private data class Controls(
        val toolbar: Toolbar, val panel: SlidingUpPanelLayout, val play: ImageButton,
        val cover: ImageView, val seek: ButterSeekBar, val volume: ButterSeekBar,
    )

    private var controls: Controls? = null
    private var media: MediaControl? = null
    private var volume: VolumeControl? = null
    private var stateSubscription: ServiceSubscription<MediaControl.PlayStateListener>? = null
    private var volumeSubscription: ServiceSubscription<VolumeControl.VolumeListener>? = null
    private var duration = 0L
    private var available = Long.MAX_VALUE
    private var playing = false
    private var seeking = false
    private var visible = false
    private var generation = 0
    private var retries = 0
    private var loading: LoadingBeamingDialogFragment? = null
    private val handler = Handler(Looper.getMainLooper())
    private val host get() = activity as? BeamPlayerActivity
    private val beam get() = context?.let(BeamManager::getInstance)
    private val info: StreamInfo? get() = host?.getInfo()

    private val deviceListener = object : BeamDeviceListener() {
        override fun onDeviceDisconnected(device: ConnectableDevice) {
            val activity = host ?: return
            val stream = info ?: return
            VideoPlayerActivity.startActivity(activity, stream, controls?.seek?.progress?.toLong() ?: 0L)
            activity.finish()
        }
    }

    private val stateListener = object : MediaControl.PlayStateListener {
        override fun onSuccess(state: MediaControl.PlayStateStatus) = ThreadUtils.runOnUiThread {
            val ui = controls ?: return@runOnUiThread
            playing = state == MediaControl.PlayStateStatus.Playing
            updatePlayButton(ui)
            if (playing) {
                dismissLoading()
                media?.getDuration(durationListener)
            }
        }
        override fun onError(error: ServiceCommandError) = Unit
    }

    private val durationListener = object : MediaControl.DurationListener {
        override fun onSuccess(value: Long) = ThreadUtils.runOnUiThread {
            duration = value.coerceIn(0, Int.MAX_VALUE.toLong())
            controls?.seek?.max = duration.toInt()
            updateBuffer()
        }
        override fun onError(error: ServiceCommandError) = Unit
    }

    private val volumeListener = object : VolumeControl.VolumeListener {
        override fun onSuccess(value: Float) = ThreadUtils.runOnUiThread {
            controls?.volume?.progress = (value.coerceIn(0f, 1f) * 100).toInt()
        }
        override fun onError(error: ServiceCommandError) = Unit
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!visible || controls == null) return
            media?.getPosition(object : MediaControl.PositionListener {
                override fun onSuccess(position: Long) = ThreadUtils.runOnUiThread {
                    val ui = controls ?: return@runOnUiThread
                    if (!seeking) ui.seek.progress = position.coerceIn(0, duration).toInt()
                    if (position > 0) dismissLoading()
                }
                override fun onError(error: ServiceCommandError) = Unit
            })
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_beamplayer, container, false)

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        generation++
        val ui = Controls(view.findViewById(R.id.toolbar), view.findViewById(R.id.sliding_layout),
            view.findViewById(R.id.play_button), view.findViewById(R.id.cover_image),
            view.findViewById(R.id.seekbar), view.findViewById(R.id.volumebar))
        controls = ui
        val activity = host ?: return
        val stream = info ?: return
        activity.setSupportActionBar(ui.toolbar)
        activity.supportActionBar?.apply { setDisplayHomeAsUpEnabled(true); title = "" }
        ui.toolbar.background?.alpha = 0
        ui.toolbar.setNavigationIcon(R.drawable.abc_ic_clear_material)
        val color = stream.getPaletteColor()?.takeIf { it != -1 } ?: resources.getColor(R.color.cinema_accent)
        ui.play.background = butter.droid.base.utils.PixelUtils.changeDrawableColor(activity, R.drawable.play_button_circle, color)
        listOf(ui.seek, ui.volume).forEach { bar ->
            bar.progressDrawable?.mutate()?.setColorFilter(color, PorterDuff.Mode.SRC_IN)
            bar.thumb?.mutate()?.setColorFilter(color, PorterDuff.Mode.SRC_IN)
        }
        stream.getImageUrl()?.takeIf(String::isNotBlank)?.let {
            Picasso.get().load(it).into(ui.cover, object : com.squareup.picasso.Callback {
                override fun onSuccess() { controls?.cover?.visibility = View.VISIBLE }
                override fun onError(error: Exception) = Unit
            })
        }
        val device = beam?.connectedDevice
        val canSeek = device != null && listOf(MediaControl.Position, MediaControl.Seek, MediaControl.Duration)
            .all { device.hasCapability(it) }
        val canVolume = device != null && listOf(VolumeControl.Volume_Get, VolumeControl.Volume_Set, VolumeControl.Volume_Subscribe)
            .all { device.hasCapability(it) }
        ui.seek.visibility = if (canSeek) View.VISIBLE else View.INVISIBLE
        ui.panel.isEnabled = canVolume
        ui.panel.isTouchEnabled = canVolume
        ui.play.isEnabled = device?.hasCapability(MediaControl.Pause) == true
        ui.play.setOnClickListener { togglePlayback() }
        view.findViewById<View>(R.id.forward_button).apply {
            isEnabled = canSeek
            setOnClickListener { seekBy(10_000) }
        }
        view.findViewById<View>(R.id.backward_button).apply {
            isEnabled = canSeek
            setOnClickListener { seekBy(-10_000) }
        }
        ui.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { seeking = true }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && progress > available) bar.progress = available.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                seeking = false
                media?.seek(bar.progress.toLong().coerceAtMost(available), null)
            }
        })
        ui.volume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) volume?.setVolume(progress / 100f, null)
            }
        })
        if (savedInstanceState == null) {
            loading = LoadingBeamingDialogFragment.newInstance().apply {
                setOnCancelListener { closePlayer() }
            }
            loading?.show(childFragmentManager, "beam_loading")
        } else {
            loading = childFragmentManager.findFragmentByTag("beam_loading") as? LoadingBeamingDialogFragment
            loading?.setOnCancelListener { closePlayer() }
        }
        startVideo(canSeek, canVolume)
    }

    private fun startVideo(canSeek: Boolean, canVolume: Boolean) {
        val stream = info ?: return
        val current = generation
        beam?.playVideo(stream, object : MediaPlayer.LaunchListener {
            override fun onSuccess(result: MediaPlayer.MediaLaunchObject) = ThreadUtils.runOnUiThread {
                if (generation != current || controls == null) return@runOnUiThread
                val player = result.mediaControl ?: return@runOnUiThread showFailure(canSeek, canVolume)
                media = player
                stateSubscription = player.subscribePlayState(stateListener)
                player.getPlayState(stateListener)
                if (canVolume) {
                    volume = beam?.volumeControl
                    volumeSubscription = volume?.subscribeVolume(volumeListener)
                    volume?.getVolume(volumeListener)
                }
                if (canSeek) {
                    player.getDuration(durationListener)
                    startPolling()
                }
                val resume = host?.getResumePosition() ?: 0L
                if (resume > 0) player.seek(resume, null)
                context?.let { it.startService(Intent(it, BeamPlayerNotificationService::class.java)) }
            }
            override fun onError(error: ServiceCommandError) = ThreadUtils.runOnUiThread {
                if (generation == current && controls != null) {
                    if (retries++ < 2) handler.postDelayed({
                        if (generation == current && controls != null) startVideo(canSeek, canVolume)
                    }, 1000)
                    else showFailure(canSeek, canVolume)
                }
            }
        }) ?: showFailure(canSeek, canVolume)
    }

    private fun showFailure(canSeek: Boolean, canVolume: Boolean) {
        val activity = host ?: return
        dismissLoading()
        OptionDialogFragment.show(activity, childFragmentManager, R.string.unknown_error, R.string.beaming_failed,
            android.R.string.yes, android.R.string.no, object : OptionDialogFragment.Listener {
                override fun onSelectionPositive() { retries = 0; startVideo(canSeek, canVolume) }
                override fun onSelectionNegative() { closePlayer() }
            })
    }

    private fun updatePlayButton(ui: Controls) {
        ui.play.setImageResource(if (playing) R.drawable.ic_av_pause else R.drawable.ic_av_play)
        ui.play.contentDescription = getString(if (playing) R.string.pause else R.string.play)
    }

    private fun togglePlayback() {
        val player = media ?: return
        val response = object : ResponseListener<Any> {
            override fun onSuccess(result: Any) { player.getPlayState(stateListener) }
            override fun onError(error: ServiceCommandError) { player.getPlayState(stateListener) }
        }
        if (playing) player.pause(response) else player.play(response)
    }

    private fun seekBy(delta: Long) {
        val position = controls?.seek?.progress?.toLong() ?: return
        media?.seek((position + delta).coerceIn(0, minOf(duration, available)), null)
    }

    private fun updateBuffer() {
        controls?.seek?.apply {
            val value = minOf(duration, available).coerceAtLeast(0).toInt()
            secondaryProgress = 0
            secondaryProgress = value
        }
    }

    private fun startPolling() { handler.removeCallbacks(poll); if (visible) handler.post(poll) }
    private fun dismissLoading() {
        loading?.takeIf { it.isAdded && !childFragmentManager.isStateSaved }?.dismiss()
        loading = null
    }
    private fun closePlayer() {
        host?.getService()?.stopStreaming()
        beam?.stopVideo()
        host?.finish()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        beam?.addDeviceListener(deviceListener)
        if (media != null) startPolling()
    }
    override fun onPause() {
        visible = false
        handler.removeCallbacks(poll)
        beam?.removeDeviceListener(deviceListener)
        super.onPause()
    }
    override fun onDestroyView() {
        generation++
        handler.removeCallbacksAndMessages(null)
        stateSubscription?.unsubscribe()
        volumeSubscription?.unsubscribe()
        stateSubscription = null
        volumeSubscription = null
        controls?.let { Picasso.get().cancelRequest(it.cover) }
        context?.stopService(Intent(context, BeamPlayerNotificationService::class.java))
        controls = null
        media = null
        volume = null
        loading = null
        super.onDestroyView()
    }

    override fun onStreamProgress(torrent: Torrent, status: StreamStatus) = ThreadUtils.runOnUiThread {
        if (status.fileSize > 0) {
            available = (duration * (status.contiguousBytes.toDouble() / status.fileSize).coerceIn(0.0, 1.0)).toLong()
            updateBuffer()
        }
    }
    override fun onStreamStarted(torrent: Torrent) = Unit
    override fun onStreamPrepared(torrent: Torrent) = Unit
    override fun onStreamReady(torrent: Torrent) = Unit
    override fun onStreamError(torrent: Torrent?, error: Exception) = Unit
    override fun onServerReady(url: String) = Unit
    override fun onStreamStopped() = Unit

    companion object { const val REFRESH_INTERVAL_MS = 1000 }
}
