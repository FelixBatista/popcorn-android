// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import androidx.leanback.app.PlaybackSupportFragment
import androidx.leanback.widget.AbstractDetailsDescriptionPresenter
import androidx.leanback.widget.Action
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.ControlButtonPresenterSelector
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.OnActionClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.leanback.widget.PlaybackControlsRow
import androidx.leanback.widget.PlaybackControlsRow.ClosedCaptioningAction
import androidx.leanback.widget.PlaybackControlsRow.FastForwardAction
import androidx.leanback.widget.PlaybackControlsRow.PlayPauseAction
import androidx.leanback.widget.PlaybackControlsRow.RewindAction
import androidx.leanback.widget.PlaybackControlsRowPresenter
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import butter.droid.base.activities.TorrentActivity
import butter.droid.base.content.preferences.DefaultQuality
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.fragments.BaseVideoPlayerFragment
import butter.droid.base.vlc.PlayerThumbnailPreview
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.TVProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.PrefUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVStreamLoadingActivity
import butter.droid.tv.activities.TVVideoPlayerActivity
import butter.droid.tv.ui.TVStreamPicker
import butter.droid.tv.utils.TVStreamAccess
import butter.droid.tv.events.*
import de.greenrobot.event.EventBus

/** Leanback transport controls, including remote seek and episode navigation. */
@Suppress("DEPRECATION")
class TVPlaybackOverlayFragment : PlaybackSupportFragment(), OnActionClickedListener,
    OnItemViewSelectedListener, View.OnKeyListener {

    private lateinit var providers: ProviderManager
    private lateinit var rows: ArrayObjectAdapter
    private lateinit var primary: ArrayObjectAdapter
    private lateinit var secondary: ArrayObjectAdapter
    private lateinit var presenter: PlaybackControlsRowPresenter
    private lateinit var controls: PlaybackControlsRow
    private lateinit var playPause: PlayPauseAction
    private lateinit var captions: ClosedCaptioningAction
    private lateinit var scale: ScaleVideoAction
    private var forward: FastForwardAction? = null
    private var rewind: RewindAction? = null
    private var nextAction: PlaybackControlsRow.SkipNextAction? = null
    private var previousAction: PlaybackControlsRow.SkipPreviousAction? = null
    private var advancedAction: Action? = null
    private var preview: PlayerThumbnailPreview? = null
    private var info: StreamInfo? = null
    private var show: Show? = null
    private var next: Episode? = null
    private var previous: Episode? = null
    private var streamPicker: TVStreamPicker? = null
    private var loadingEpisode = false
    private var keepRegistration = false
    private var ready = false
    private var subtitlesEnabled = true
    private var selectedAction = 0L
    private var mode = NONE
    private var seekAmount = 0
    private var seekDirection = NONE
    private var heldSeek = false
    private var speed = SeekForwardEvent.MINIMUM_SEEK_SPEED
    private var buffered = 0
    private var current = 0
    private val handler = Handler(Looper.getMainLooper())

    private val seekTick = object : Runnable {
        override fun run() {
            if (mode == NONE) {
                preview?.close()
                preview = null
                if (seekAmount > 0) when (seekDirection) {
                    FORWARD -> EventBus.getDefault().post(SeekForwardEvent().apply { seek = seekAmount })
                    BACKWARD -> EventBus.getDefault().post(SeekBackwardEvent().apply { setSeek(seekAmount) })
                }
                seekAmount = 0
                seekDirection = NONE
                return
            }
            val delta = if (mode == FORWARD) speed else -speed
            val target = (controls.currentTime.toLong() + delta).coerceIn(0, controls.totalTime.coerceAtLeast(0).toLong()).toInt()
            val actual = kotlin.math.abs(target - controls.currentTime)
            if (actual > 0) {
                heldSeek = true
                controls.currentTime = target
                if (preview == null) {
                    val location = info?.getVideoLocation().orEmpty()
                    if (location.startsWith("file://") || location.startsWith("/") || location.startsWith("content://"))
                        preview = activity?.let { PlayerThumbnailPreview(it, location) }
                }
                preview?.show(target.toLong())
                seekAmount = (seekAmount.toLong() + actual).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                rows.notifyArrayItemRangeChanged(0, 1)
            }
            handler.postDelayed(this, 100)
        }
    }
    private val speedTick = object : Runnable {
        override fun run() {
            if (mode != NONE) {
                speed = (speed.toLong() * 2).coerceAtMost(60_000).toInt()
                handler.postDelayed(this, 5000)
            } else speed = SeekForwardEvent.MINIMUM_SEEK_SPEED
        }
    }

    // Leanback exposes fade callbacks as a restricted API, as used by the original TV controls.
    @SuppressLint("RestrictedApi")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        providers = TVButterApplication.getAppContext().component.providerManager()
        setFadeCompleteListener(object : OnFadeCompleteListener() {
            override fun onFadeInComplete() {
                super.onFadeInComplete()
                if (::controls.isInitialized) {
                    controls.currentTime = current
                    controls.bufferedProgress = buffered
                }
                selectedAction = if (::playPause.isInitialized) playPause.id else 0
                if (::rows.isInitialized) rows.notifyArrayItemRangeChanged(0, rows.size())
            }
            override fun onFadeOutComplete() {
                super.onFadeOutComplete()
                mode = NONE
                selectedAction = 0
            }
        })
        backgroundType = BG_LIGHT
        setFadingEnabled(false)
        setOnItemViewSelectedListener(this)
        setOnKeyInterceptListener(this)
        val selectors = ClassPresenterSelector()
        presenter = PlaybackControlsRowPresenter(DescriptionPresenter()).apply { setSecondaryActionsHidden(false) }
        selectors.addClassPresenter(PlaybackControlsRow::class.java, presenter)
        selectors.addClassPresenter(ListRow::class.java, ListRowPresenter())
        rows = ArrayObjectAdapter(selectors)
        adapter = rows
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        info = (activity as? BaseVideoPlayerFragment.Callback)?.getInfo()
        setupEpisodes()
        setupControls(false)
    }

    override fun onResume() {
        super.onResume()
        if (!EventBus.getDefault().isRegistered(this)) EventBus.getDefault().register(this)
    }

    override fun onPause() {
        super.onPause()
        cancelSeek()
        if (!keepRegistration) {
            if (::playPause.isInitialized) {
                playPause.setIndex(PlayPauseAction.PLAY)
                setFadingEnabled(false)
                notifyAction(playPause)
            }
            if (EventBus.getDefault().isRegistered(this)) EventBus.getDefault().unregister(this)
        }
    }

    override fun onDestroy() {
        cancelSeek()
        if (EventBus.getDefault().isRegistered(this)) EventBus.getDefault().unregister(this)
        super.onDestroy()
    }

    override fun onDestroyView() {
        streamPicker?.dismiss()
        streamPicker = null
        super.onDestroyView()
    }

    fun setKeepEventBusRegistration(value: Boolean) { keepRegistration = value }

    override fun onActionClicked(action: Action) {
        when (action.id) {
            playPause.id -> {
                val play = playPause.index == PlayPauseAction.PLAY
                EventBus.getDefault().post(if (play) StartPlaybackEvent() else PausePlaybackEvent())
                setFadingEnabled(play)
            }
            scale.id -> EventBus.getDefault().post(ScaleVideoEvent())
            captions.id -> EventBus.getDefault().post(ConfigureSubtitleEvent())
            forward?.id -> if (!heldSeek) EventBus.getDefault().post(SeekForwardEvent().apply { seek = 10_000 })
            rewind?.id -> if (!heldSeek) EventBus.getDefault().post(SeekBackwardEvent().apply { setSeek(10_000) })
            previousAction?.id -> previous?.let(::playEpisode)
            nextAction?.id -> next?.let(::playEpisode)
            advancedAction?.id -> (activity?.supportFragmentManager?.findFragmentById(R.id.fragment)
                as? BaseVideoPlayerFragment)?.showAdvancedPlayerSettings()
            R.id.action_local_devices.toLong() -> startActivity(
                android.content.Intent(requireContext(), butter.droid.base.pairing.PairingActivity::class.java))
        }
        if (action is PlaybackControlsRow.MultiAction) notifyAction(action)
    }

    override fun onItemSelected(holder: Presenter.ViewHolder?, item: Any?, rowHolder: RowPresenter.ViewHolder?, row: Row?) {
        mode = NONE
        selectedAction = (item as? Action)?.id ?: 0
    }

    override fun onKey(view: View, keyCode: Int, event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_DPAD_CENTER) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val direction = when (selectedAction) {
                forward?.id -> FORWARD
                rewind?.id -> BACKWARD
                else -> NONE
            }
            if (direction != NONE) {
                cancelSeek()
                mode = direction
                seekDirection = direction
                heldSeek = false
                handler.postDelayed(seekTick, 100)
                handler.postDelayed(speedTick, 5000)
            }
        } else if (event.action == KeyEvent.ACTION_UP) mode = NONE
        return false
    }

    private fun cancelSeek() {
        handler.removeCallbacks(seekTick)
        handler.removeCallbacks(speedTick)
        preview?.close()
        preview = null
        mode = NONE
        seekAmount = 0
        seekDirection = NONE
        heldSeek = false
        speed = SeekForwardEvent.MINIMUM_SEEK_SPEED
    }

    /** EventBus dispatches these events from the player fragment. */
    fun onEvent(event: Any) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { if (isAdded) onEvent(event) }
            return
        }
        if (!::controls.isInitialized) return
        when (event) {
            is UpdatePlaybackStateEvent -> {
                if (event.isPlaying && !ready) setupControls(true)
                playPause.setIndex(if (event.isPlaying) PlayPauseAction.PAUSE else PlayPauseAction.PLAY)
                setFadingEnabled(event.isPlaying)
                notifyAction(playPause)
                rows.notifyArrayItemRangeChanged(0, rows.size())
            }
            is PlaybackProgressChangedEvent -> {
                val duration = event.duration.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                if (duration > 0 && controls.totalTime != duration) controls.totalTime = duration
                if (seekAmount != 0 && mode != NONE) return
                current = event.currentTime.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                if (!isHidden) controls.currentTime = current
            }
            is StreamProgressChangedEvent -> {
                val progress = event.bufferedTime.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                if (progress != buffered) {
                    buffered = progress
                    if (!isHidden) controls.bufferedProgress = progress
                }
            }
            is ToggleSubtitleEvent -> {
                captions.setIndex(if (event.isEnabled) ClosedCaptioningAction.ON else ClosedCaptioningAction.OFF)
                notifyAction(captions)
            }
        }
    }

    fun toggleSubtitleAction(enabled: Boolean) {
        subtitlesEnabled = enabled
        if (!::secondary.isInitialized || !::captions.isInitialized) return
        val index = secondary.indexOf(captions)
        if (enabled && index < 0) secondary.add(captions)
        else if (!enabled && index >= 0) secondary.remove(captions)
        rows.notifyArrayItemRangeChanged(0, rows.size())
    }

    private fun setupControls(isReady: Boolean) {
        val host = activity ?: return
        ready = isReady
        rows.clear()
        controls = PlaybackControlsRow(info).apply {
            currentTime = current
            bufferedProgress = buffered
        }
        val selector = ControlButtonPresenterSelector()
        primary = ArrayObjectAdapter(selector)
        controls.primaryActionsAdapter = primary
        playPause = PlayPauseAction(host)
        if (isReady) {
            previousAction = previous?.let { PlaybackControlsRow.SkipPreviousAction(host) }
            previousAction?.let(primary::add)
            rewind = RewindAction(host).also(primary::add)
            primary.add(playPause)
            forward = FastForwardAction(host).also(primary::add)
            nextAction = next?.let { PlaybackControlsRow.SkipNextAction(host) }
            nextAction?.let(primary::add)
        } else primary.add(playPause)
        secondary = ArrayObjectAdapter(selector)
        controls.secondaryActionsAdapter = secondary
        scale = ScaleVideoAction(host)
        captions = ClosedCaptioningAction(host).apply {
            icon = ResourcesCompat.getDrawable(resources, R.drawable.ic_av_subs, host.theme)
            setIndex(if (info?.getSubtitleLanguage()?.let { it != SubsProvider.SUBTITLE_LANGUAGE_NONE } == true)
                ClosedCaptioningAction.ON else ClosedCaptioningAction.OFF)
        }
        secondary.add(scale)
        advancedAction = Action(R.id.action_player_features.toLong()).apply {
            icon = ResourcesCompat.getDrawable(resources, R.drawable.ic_av_volume, host.theme)
            label1 = getString(R.string.player_features)
        }
        secondary.add(advancedAction)
        secondary.add(Action(R.id.action_local_devices.toLong()).apply {
            icon = ResourcesCompat.getDrawable(resources, android.R.drawable.ic_menu_share, host.theme)
            label1 = getString(butter.droid.base.R.string.plan3_local_devices)
        })
        if (subtitlesEnabled) secondary.add(captions)
        rows.add(controls)
        presenter.setOnActionClickedListener(this)
        rows.notifyArrayItemRangeChanged(0, rows.size())
    }

    private fun notifyAction(action: Action) {
        if (!::primary.isInitialized || !::secondary.isInitialized) return
        for (adapter in listOf(primary, secondary)) {
            val index = adapter.indexOf(action)
            if (index >= 0) {
                adapter.notifyArrayItemRangeChanged(index, 1)
                return
            }
        }
    }

    private fun setupEpisodes() {
        val stream = info ?: return
        if (!stream.isShow()) return
        val episode = stream.getMedia() as? Episode ?: return
        @Suppress("DEPRECATION")
        show = activity?.intent?.getParcelableExtra(TVVideoPlayerActivity.EXTRA_SHOW_INFO)
        val ordering = compareBy<Episode>({ it.season }, { it.episode })
        val episodes = show?.episodes.orEmpty()
        previous = episodes.filter { ordering.compare(it, episode) < 0 }.maxWithOrNull(ordering)
        next = episodes.filter { ordering.compare(it, episode) > 0 }.minWithOrNull(ordering)
    }

    private fun playEpisode(episode: Episode) {
        val host = activity ?: return
        val currentShow = show ?: return
        val profileId = LibraryStore.activeProfileId(host)
        if (!TVStreamAccess.allowsEpisode(host, currentShow, episode, profileId)) return
        streamPicker?.dismiss()
        val picker = TVStreamPicker(
            host, episode.title.orEmpty(), episode.torrents,
            onRequest = { target ->
                val provider = providers.getMediaProvider(ProviderManager.PROVIDER_TYPE_SHOW) as? TVProvider
                if (provider == null) {
                    target.setError()
                    null
                }
                else provider.getEpisodeStreams(currentShow, episode, object : TVProvider.EpisodeStreamsCallback {
                    override fun onSuccess(streams: Map<String, Media.Torrent>) = host.runOnUiThread {
                        target.setStreams(streams)
                    }
                    override fun onFailure(e: Exception) = host.runOnUiThread { target.setError() }
                })
            },
            canPlay = {
                isAdded && activity === host && show === currentShow &&
                    TVStreamAccess.allowsEpisode(host, currentShow, episode, profileId)
            },
            originalLanguage = currentShow.originalLanguage,
            onPlay = { choice ->
                val torrent = choice.torrent
                onTorrentSelected(currentShow, episode, torrent,
                    torrent.quality?.takeIf(String::isNotBlank) ?: choice.key, profileId, choice.automatic)
            },
        )
        streamPicker = picker
        picker.show()
    }

    private fun onTorrentSelected(currentShow: Show, episode: Episode, torrent: Media.Torrent, quality: String,
                                  profileId: String, automatic: Boolean = false) {
        val host = activity ?: return
        if (show !== currentShow || !TVStreamAccess.allowsEpisode(host, currentShow, episode, profileId)) return
        (host as? TorrentActivity)?.getTorrentService()?.stopStreaming()
        val subtitle = PrefUtils.get(host, Prefs.SUBTITLE_DEFAULT, SubsProvider.SUBTITLE_LANGUAGE_NONE)
        val stream = StreamInfo(episode, currentShow, torrent.url, torrent.file, subtitle, quality)
        if (automatic) stream.markAutomatic()
        if (host is TVVideoPlayerActivity) host.skipTo(stream, currentShow)
        else TVStreamLoadingActivity.startActivity(host, stream, currentShow)
    }

    private class DescriptionPresenter : AbstractDetailsDescriptionPresenter() {
        override fun onBindDescription(holder: ViewHolder, item: Any?) {
            val stream = item as? StreamInfo ?: return
            if (stream.isShow()) {
                holder.title.text = stream.getShowTitle()
                holder.subtitle.text = stream.getShowEpisodeTitle()
            } else holder.title.text = stream.getTitle()
        }
    }

    private class ScaleVideoAction(context: Context) : Action(R.id.control_scale.toLong()) {
        init {
            icon = ResourcesCompat.getDrawable(context.resources, R.drawable.ic_av_aspect_ratio, context.theme)
            label1 = context.getString(R.string.scale)
        }
    }

    companion object {
        private const val NONE = 0
        private const val FORWARD = 1
        private const val BACKWARD = 2
    }
}
