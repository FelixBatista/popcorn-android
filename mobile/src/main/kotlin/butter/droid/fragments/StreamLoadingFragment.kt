// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.BeamPlayerActivity
import butter.droid.activities.VideoPlayerActivity
import butter.droid.activities.StreamLoadingActivity
import butter.droid.base.providers.media.models.Show
import butter.droid.base.beaming.BeamManager
import butter.droid.base.content.preferences.DefaultPlayer
import butter.droid.base.fragments.BaseStreamLoadingFragment
import butter.droid.base.fragments.dialog.StringArraySelectorDialogFragment
import butter.droid.base.utils.PixelUtils
import butter.droid.base.utils.PlaybackResumeStore
import butter.droid.base.utils.SourceSwitch
import butter.droid.base.utils.ThreadUtils
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.squareup.picasso.Picasso
import java.text.DecimalFormat

/** Displays buffering status and hands the prepared stream to the selected player. */
class StreamLoadingFragment : BaseStreamLoadingFragment() {
    private data class LoadingViews(
        val progress: ProgressBar, val primary: TextView, val secondary: TextView,
        val tertiary: TextView, val background: ImageView, val external: Button,
    )
    private var views: LoadingViews? = null
    private val speedFormat = DecimalFormat("#############0.00")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MobileButterApplication.getAppContext().component.inject(this)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_streamloading, container, false)
        val ui = LoadingViews(
            root.findViewById(R.id.progress_indicator), root.findViewById(R.id.primary_textview),
            root.findViewById(R.id.secondary_textview), root.findViewById(R.id.tertiary_textview),
            root.findViewById(R.id.background_imageview), root.findViewById(R.id.startexternal_button),
        )
        views = ui
        ui.external.setOnClickListener {
            if (!isCurrentProfileAllowed()) return@setOnClickListener
            val info = mStreamInfo ?: return@setOnClickListener
            val intent = DefaultPlayer.createIntent(info, info.getVideoLocation())
            if (DefaultPlayer.start(intent)) setExternalPlayerIntent(intent)
        }
        val host = activity
        host?.postponeEnterTransition()
        root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(this)
                host?.startPostponedEnterTransition()
                return true
            }
        })
        return root
    }

    override fun onResume() {
        super.onResume()
        if (mPlayingExternal) setState(State.STREAMING)
    }

    @Suppress("DEPRECATION")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        val host = context ?: return
        val image = if (PixelUtils.isTablet(host)) mStreamInfo?.getHeaderImageUrl() else mStreamInfo?.getImageUrl()
        if (!image.isNullOrEmpty()) views?.background?.let { Picasso.get().load(image).fit().centerCrop().error(R.color.bg).into(it) }
    }

    override fun onDestroyView() {
        views?.background?.let { Picasso.get().cancelRequest(it) }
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
        when (state) {
            State.STREAMING -> if (extra is StreamStatus) {
                val progress = if (mPlayingExternal) extra.progress.toInt() else extra.bufferProgress
                ui.progress.isIndeterminate = false
                ui.progress.progress = progress.coerceIn(0, 100)
                ui.primary.text = "${ui.progress.progress}%"
                ui.secondary.text = if (extra.downloadSpeed < 1_000 * 1024)
                    speedFormat.format(extra.downloadSpeed / 1024.0) + " KB/s"
                else speedFormat.format(extra.downloadSpeed / 1048576.0) + " MB/s"
                ui.tertiary.text = "${extra.seeds} ${getString(R.string.seeds)}"
            }
            else -> {
                ui.primary.text = when (state) {
                    State.ERROR -> extra as? String
                    State.WAITING_DATA -> extra as? String
                    State.BUFFERING -> getString(R.string.starting_buffering)
                    State.WAITING_SUBTITLES -> getString(R.string.waiting_for_subtitles)
                    State.WAITING_TORRENT -> getString(R.string.waiting_torrent)
                    else -> null
                }
                ui.secondary.text = null
                ui.tertiary.text = null
                ui.progress.isIndeterminate = true
                ui.progress.progress = 0
            }
        }
    }

    override fun startPlayerActivity(location: String, resumePosition: Int) {
        val host = activity ?: return
        val info = mStreamInfo ?: return
        if (!isAdded || host.isFinishing) return
        info.setVideoLocation(location)
        if (SourceSwitch.startPlayerIfNeeded(host, VideoPlayerActivity::class.java, VideoPlayerActivity.INFO,
                StreamLoadingActivity.EXTRA_SHOW, info)) return
        @Suppress("DEPRECATION")
        val show = host.intent.getParcelableExtra<Show>(StreamLoadingActivity.EXTRA_SHOW)
        val position = if (host.intent.hasExtra(butter.droid.base.pairing.PairingRuntime.HANDOFF_POSITION))
            host.intent.getLongExtra(butter.droid.base.pairing.PairingRuntime.HANDOFF_POSITION, 0).coerceAtLeast(0)
        else PlaybackResumeStore.get(host, info).takeIf { it > 0 } ?: resumePosition.toLong()
        if (host.intent.hasExtra(butter.droid.base.pairing.PairingRuntime.HANDOFF_PAUSED)) {
            VideoPlayerActivity.startEpisode(host, info, show, position,
                host.intent.getBooleanExtra(butter.droid.base.pairing.PairingRuntime.HANDOFF_PAUSED, true))
            host.finish()
            return
        }
        when {
            BeamManager.getInstance(host).isConnected -> BeamPlayerActivity.startActivity(host, info, position)
            DefaultPlayer.hasExternalDisplay(host) -> VideoPlayerActivity.startEpisode(host, info, show, position)
            else -> {
                val intent = DefaultPlayer.createIntent(info, location)
                mPlayingExternal = DefaultPlayer.start(intent)
                if (mPlayingExternal) setExternalPlayerIntent(intent)
                else VideoPlayerActivity.startEpisode(host, info, show, position)
            }
        }
        if (mPlayingExternal) views?.external?.visibility = View.VISIBLE else host.finish()
    }
}
