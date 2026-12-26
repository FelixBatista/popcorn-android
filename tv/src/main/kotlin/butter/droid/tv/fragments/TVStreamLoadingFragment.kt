// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import butter.droid.base.content.preferences.DefaultPlayer
import butter.droid.base.fragments.BaseStreamLoadingFragment
import butter.droid.base.fragments.dialog.StringArraySelectorDialogFragment
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.PlaybackResumeStore
import butter.droid.base.utils.SourceSwitch
import butter.droid.base.utils.ThreadUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVStreamLoadingActivity
import butter.droid.tv.activities.TVVideoPlayerActivity
import butter.droid.tv.utils.BackgroundUpdater
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import java.text.DecimalFormat

/** Displays TV buffering status and hands prepared streams to the player. */
class TVStreamLoadingFragment : BaseStreamLoadingFragment() {
    private data class LoadingViews(
        val progress: ProgressBar, val primary: TextView, val secondary: TextView,
        val tertiary: TextView, val external: Button,
    )
    private var views: LoadingViews? = null
    private var background: BackgroundUpdater? = null
    private val speedFormat = DecimalFormat("#############0.00")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TVButterApplication.getAppContext().component.inject(this)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_streamloading, container, false)
        val ui = LoadingViews(
            root.findViewById(R.id.progressIndicator), root.findViewById(R.id.primary_textview),
            root.findViewById(R.id.secondary_textview), root.findViewById(R.id.tertiary_textview),
            root.findViewById(R.id.startexternal_button),
        )
        views = ui
        ui.external.setOnClickListener {
            if (!isCurrentProfileAllowed()) return@setOnClickListener
            val info = mStreamInfo ?: return@setOnClickListener
            val intent = DefaultPlayer.createIntent(info, info.getVideoLocation())
            if (DefaultPlayer.start(intent)) setExternalPlayerIntent(intent)
        }
        return root
    }

    @Suppress("DEPRECATION")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        val host = activity ?: return
        background = BackgroundUpdater().also {
            it.initialise(host, R.color.black)
            it.updateBackgroundAsync(mStreamInfo?.getHeaderImageUrl())
        }
    }

    override fun onResume() {
        super.onResume()
        if (mPlayingExternal) setState(State.STREAMING)
    }

    override fun onDestroyView() {
        background?.destroy()
        background = null
        views = null
        super.onDestroyView()
    }

    override fun onStreamPrepared(torrent: Torrent) {
        if (mStreamInfo?.getTitle().isNullOrEmpty()) {
            ThreadUtils.runOnUiThread {
                if (!isAdded || view == null) return@runOnUiThread
                StringArraySelectorDialogFragment.show(
                    childFragmentManager, R.string.select_file, torrent.getFileNames().toList(), -1,
                ) { _, position ->
                    torrent.setSelectedFileIndex(position)
                    super.onStreamPrepared(torrent)
                }
            }
        } else super.onStreamPrepared(torrent)
    }

    override fun updateView(state: State, extra: Any?) {
        val ui = views ?: return
        if (state == State.STREAMING && extra is StreamStatus) {
            val progress = (if (mPlayingExternal) extra.progress.toInt() else extra.bufferProgress).coerceIn(0, 100)
            ui.progress.isIndeterminate = false
            ui.progress.progress = progress
            ui.primary.text = "$progress%"
            ui.secondary.text = if (extra.downloadSpeed < 1_000 * 1024)
                speedFormat.format(extra.downloadSpeed / 1024.0) + " KB/s"
            else speedFormat.format(extra.downloadSpeed / 1048576.0) + " MB/s"
            ui.tertiary.text = "${extra.seeds} ${getString(R.string.seeds)}"
            return
        }
        ui.primary.text = when (state) {
            State.ERROR -> extra as? String
            State.WAITING_DATA -> extra as? String
            State.BUFFERING -> getString(R.string.starting_buffering)
            State.STREAMING -> getString(R.string.streaming_started)
            State.WAITING_SUBTITLES -> getString(R.string.waiting_for_subtitles)
            State.WAITING_TORRENT -> getString(R.string.waiting_torrent)
            else -> null
        }
        ui.secondary.text = null
        ui.tertiary.text = null
        ui.progress.isIndeterminate = true
        ui.progress.progress = 0
    }

    @Suppress("DEPRECATION")
    override fun startPlayerActivity(location: String, resumePosition: Int) {
        val host = activity ?: return
        val info = mStreamInfo ?: return
        if (!isAdded || host.isFinishing) return
        info.setVideoLocation(location)
        if (SourceSwitch.startPlayerIfNeeded(host, TVVideoPlayerActivity::class.java, TVVideoPlayerActivity.EXTRA_STREAM_INFO,
                TVVideoPlayerActivity.EXTRA_SHOW_INFO, info)) return
        val position = if (host.intent.hasExtra(butter.droid.base.pairing.PairingRuntime.HANDOFF_POSITION))
            host.intent.getLongExtra(butter.droid.base.pairing.PairingRuntime.HANDOFF_POSITION, 0).coerceAtLeast(0)
        else PlaybackResumeStore.get(host, info).takeIf { it > 0 } ?: resumePosition.toLong()
        if (host.intent.hasExtra(butter.droid.base.pairing.PairingRuntime.HANDOFF_PAUSED)) {
            val show = host.intent.getParcelableExtra<Show>(TVStreamLoadingActivity.EXTRA_SHOW_INFO)
            TVVideoPlayerActivity.launch(host, info, show, position,
                host.intent.getBooleanExtra(butter.droid.base.pairing.PairingRuntime.HANDOFF_PAUSED, true))
            host.finish()
            return
        }
        val intent = DefaultPlayer.createIntent(info, location)
        mPlayingExternal = DefaultPlayer.start(intent)
        if (mPlayingExternal) {
            setExternalPlayerIntent(intent)
            views?.external?.visibility = View.VISIBLE
        } else {
            val show = host.intent.getParcelableExtra<Show>(TVStreamLoadingActivity.EXTRA_SHOW_INFO)
            TVVideoPlayerActivity.launch(host, info, show, position)
            host.finish()
        }
    }
}
