// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.app.AlertDialog
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Html
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Display
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AnimationUtils
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.RelativeLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GestureDetectorCompat
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.BeamPlayerActivity
import butter.droid.activities.VideoPlayerActivity
import butter.droid.base.content.preferences.DefaultPlayer
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.fragments.BaseVideoPlayerFragment
import butter.droid.base.fragments.dialog.StringArraySelectorDialogFragment
import butter.droid.base.subs.Caption
import butter.droid.base.utils.AnimUtils
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PixelUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StringUtils
import butter.droid.base.utils.VersionUtils
import butter.droid.base.vlc.PlayerThumbnailPreview
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.StreamInfo
import butter.droid.activities.StreamLoadingActivity
import butter.droid.base.utils.SourceSwitch
import butter.droid.base.widget.StrokedTextView
import butter.droid.widget.ButterSeekBar
import butter.droid.widget.StrokedRobotoTextView
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent

/** Touch controls and display routing for the Android player. LibVLC is owned by the base fragment. */
class VideoPlayerFragment : BaseVideoPlayerFragment(), View.OnSystemUiVisibilityChangeListener {
    private data class PlayerViews(
        val toolbar: Toolbar,
        val progress: ProgressBar,
        val surface: SurfaceView,
        val subtitles: StrokedRobotoTextView,
        val controls: RelativeLayout,
        val info: TextView,
        val seek: ButterSeekBar,
        val play: ImageButton,
        val forward: ImageButton,
        val rewind: ImageButton,
        val subtitleButton: ImageButton,
        val currentTime: TextView,
        val length: TextView,
    )

    private var views: PlayerViews? = null
    private var preview: PlayerThumbnailPreview? = null
    private var unlockButton: android.widget.Button? = null
    private var repeatedSeek: Runnable? = null
    private var audio: AudioManager? = null
    private var gestures: GestureDetectorCompat? = null
    private var displayController: ExternalDisplayController? = null
    private var decor: View? = null
    private val handler = Handler(Looper.getMainLooper())
    private var overlayVisible = true
    private var lastSystemVisibility = 0
    private var lastSystemShow = 0L
    private var touchAction = TOUCH_NONE
    private var touchX = 0f
    private var touchY = 0f
    private var surfaceRange = 0
    private var audioMax = 0
    private var volume = 0f
    private var firstBrightnessGesture = true
    private var restoreAutoBrightness = -1f
    private val hideOverlayTask = Runnable { hideOverlay() }
    private val hideInfoTask = Runnable { hidePlayerInfo() }

    private val gestureListener = object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(event: MotionEvent): Boolean {
            togglePlayPause()
            return true
        }

        override fun onDown(event: MotionEvent) = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (touchAction == TOUCH_NONE && overlayVisible) hideOverlay() else showOverlay()
            return true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MobileButterApplication.getAppContext().component.inject(this)
        mShowReload = true
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_videoplayer, container, false)

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ui = PlayerViews(
            view.findViewById(R.id.toolbar), view.findViewById(R.id.progress_indicator),
            view.findViewById(R.id.video_surface), view.findViewById(R.id.subtitle_text),
            view.findViewById(R.id.control_layout), view.findViewById(R.id.player_info),
            view.findViewById(R.id.control_bar), view.findViewById(R.id.play_button),
            view.findViewById(R.id.forward_button), view.findViewById(R.id.rewind_button),
            view.findViewById(R.id.subs_button), view.findViewById(R.id.current_time),
            view.findViewById(R.id.length_time),
        )
        views = ui
        view.setOnTouchListener { _, event -> onTouchEvent(event) }
        if (LocaleUtils.isRTL(LocaleUtils.getCurrent())) {
            val forward = ui.forward.drawable
            ui.forward.setImageDrawable(ui.rewind.drawable)
            ui.rewind.setImageDrawable(forward)
        }
        val color = resources.getColor(R.color.cinema_accent)
        val drawable = ui.seek.progressDrawable
        val progress = when {
            !VersionUtils.isLollipop() -> resources.getDrawable(R.drawable.scrubber_progress_horizontal) as LayerDrawable
            drawable is StateListDrawable -> drawable.current as? LayerDrawable
            else -> drawable as? LayerDrawable
        }
        if (progress != null) {
            progress.findDrawableByLayerId(android.R.id.progress)?.setColorFilter(color, PorterDuff.Mode.SRC_IN)
            progress.findDrawableByLayerId(android.R.id.secondaryProgress)?.setColorFilter(color, PorterDuff.Mode.SRC_IN)
            ui.seek.progressDrawable = progress
        }
        ui.seek.getThumbDrawable()?.setColorFilter(color, PorterDuff.Mode.SRC_IN)
        gestures = GestureDetectorCompat(requireContext(), gestureListener).also {
            it.setOnDoubleTapListener(gestureListener)
        }
        ui.play.setOnClickListener { togglePlayPause() }
        ui.rewind.setOnClickListener { seekBackwardClick() }
        ui.forward.setOnClickListener { seekForwardClick() }
        installRepeatedSeek(ui.forward, 1)
        installRepeatedSeek(ui.rewind, -1)
        view.findViewById<View>(R.id.scale_button).setOnClickListener { scaleClick() }
        view.findViewById<View>(R.id.stop_button).setOnClickListener { (activity as? VideoPlayerActivity)?.stopPlayback() }
        ui.subtitleButton.setOnClickListener { subsClick() }
        ui.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                setSeeking(true)
                val location = mCallback?.getInfo()?.getVideoLocation().orEmpty()
                if (location.startsWith("file://") || location.startsWith("/") || location.startsWith("content://")) {
                    preview?.close()
                    preview = activity?.let { PlayerThumbnailPreview(it, location) }
                    preview?.show(seekBar.progress.toLong())
                }
            }
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                setSeeking(false)
                preview?.close()
                preview = null
            }
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && isSeeking()) {
                    preview?.show(progress.toLong())
                    setLastSubtitleCaption(null)
                    setCurrentTime(progress.toLong())
                    onProgressChanged(getCurrentTime(), getDuration())
                    progressSubtitleCaption()
                }
            }
        })
    }

    @Suppress("DEPRECATION")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        val ui = views ?: return
        val host = requireActivity() as AppCompatActivity
        host.setSupportActionBar(ui.toolbar)
        ui.surface.visibility = View.VISIBLE
        ui.toolbar.setOnTouchListener { _, event -> onTouchEvent(event); true }
        audio = host.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioMax = audio!!.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        decor = host.window.decorView.also { it.setOnSystemUiVisibilityChangeListener(this) }
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.JELLY_BEAN_MR2) {
            host.window.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
            val statusHeight = PixelUtils.getStatusBarHeight(host)
            ui.toolbar.layoutParams = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                resources.getDimensionPixelSize(R.dimen.abc_action_bar_default_height_material) + statusHeight,
            )
            ui.toolbar.setPadding(ui.toolbar.paddingLeft, statusHeight, ui.toolbar.paddingRight, ui.toolbar.paddingBottom)
        }
        val quality = mCallback?.getInfo()?.getQuality()
        val title = mMedia?.title
        host.supportActionBar?.apply {
            this.title = if (title == null) getString(R.string.now_playing) else
                getString(R.string.now_playing) + ": " + title + (quality?.let { " ($it)" } ?: "")
            setDisplayHomeAsUpEnabled(true)
        }
        ui.subtitles.setTextColor(PrefUtils.get(host, Prefs.SUBTITLE_COLOR, Color.WHITE))
        ui.subtitles.setStrokeColor(PrefUtils.get(host, Prefs.SUBTITLE_STROKE_COLOR, Color.BLACK))
        ui.subtitles.setStrokeWidth(TypedValue.COMPLEX_UNIT_DIP, PrefUtils.get(host, Prefs.SUBTITLE_STROKE_WIDTH, 2))
        host.volumeControlStream = AudioManager.STREAM_MUSIC
        displayController = ExternalDisplayController(host)
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        fun item(id: Int, title: Int, icon: Int?, action: Int): MenuItem =
            menu.findItem(id) ?: menu.add(Menu.NONE, id, Menu.NONE, title).apply {
                if (icon != null) setIcon(icon)
                setShowAsAction(action)
            }
        item(MENU_AUDIO_TRACK, R.string.audio_track, R.drawable.ic_av_volume, MenuItem.SHOW_AS_ACTION_IF_ROOM)
        item(MENU_EXTERNAL_DISPLAY, R.string.external_display, R.drawable.ic_action_external_display, MenuItem.SHOW_AS_ACTION_ALWAYS)
            .isVisible = displayController?.hasExternalDisplay() == true
        item(MENU_PLAYBACK_SPEED, R.string.playback_speed, null, MenuItem.SHOW_AS_ACTION_NEVER)
        item(MENU_OPEN_EXTERNAL, R.string.open_in_external_player, null, MenuItem.SHOW_AS_ACTION_NEVER)
        item(MENU_LOCAL_DEVICES, butter.droid.base.R.string.plan3_local_devices, null, MenuItem.SHOW_AS_ACTION_NEVER)
        item(MENU_PICTURE_IN_PICTURE, R.string.picture_in_picture, null, MenuItem.SHOW_AS_ACTION_NEVER)
            .isVisible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && displayController?.isShowingExternalDisplay() != true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        MENU_AUDIO_TRACK -> { showAudioTrackSelector(); true }
        MENU_EXTERNAL_DISPLAY -> { toggleExternalDisplay(); true }
        MENU_PLAYBACK_SPEED -> { showPlaybackSpeedSelector(); true }
        MENU_PICTURE_IN_PICTURE -> { enterPictureInPicture(); true }
        MENU_OPEN_EXTERNAL -> { openInExternalPlayer(); true }
        MENU_LOCAL_DEVICES -> {
            startActivity(android.content.Intent(requireContext(), butter.droid.base.pairing.PairingActivity::class.java))
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    override fun onResume() {
        super.onResume()
        displayController?.start()
    }

    override fun onPlaybackEndReached() { views?.surface?.keepScreenOn = false }

    @Suppress("DEPRECATION")
    override fun onStop() {
        super.onStop()
        val host = activity ?: return
        if (restoreAutoBrightness >= 0f) {
            try {
                Settings.System.putInt(host.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (restoreAutoBrightness * 255f).toInt())
                Settings.System.putInt(host.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            } catch (_: SecurityException) {
                // System settings access can be revoked while the player is open.
            }
            restoreAutoBrightness = -1f
        }
    }

    override fun onDestroyView() {
        repeatedSeek?.let(handler::removeCallbacks)
        repeatedSeek = null
        preview?.close()
        preview = null
        removeUnlockButton()
        displayController?.stop()
        displayController = null
        decor?.setOnSystemUiVisibilityChangeListener(null)
        decor = null
        handler.removeCallbacksAndMessages(null)
        gestures = null
        audio = null
        super.onDestroyView()
        views = null
    }

    override fun getVideoSurface(): SurfaceView? = views?.surface
    override fun shouldAttachVideoSurfaceOnResume() = displayController?.isShowingExternalDisplay() != true

    @Suppress("DEPRECATION")
    fun onTouchEvent(event: MotionEvent): Boolean {
        if (unlockButton != null) return true
        val ui = views ?: return false
        val host = activity ?: return false
        gestures?.onTouchEvent(event)
        val screen = DisplayMetrics().also { host.windowManager.defaultDisplay.getMetrics(it) }
        if (surfaceRange == 0) surfaceRange = minOf(screen.widthPixels, screen.heightPixels).coerceAtLeast(1)
        val dy = event.rawY - touchY
        val dx = event.rawX - touchX
        val slope = if (dx == 0f) Float.POSITIVE_INFINITY else kotlin.math.abs(dy / dx)
        val distance = if (screen.xdpi > 0) dx / screen.xdpi * 2.54f else 0f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchY = event.rawY
                touchX = event.rawX
                volume = (audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).toFloat()
                touchAction = TOUCH_NONE
            }
            MotionEvent.ACTION_MOVE -> if (slope > 2) {
                touchY = event.rawY
                touchX = event.rawX
                if (touchX > screen.widthPixels / 2) {
                    volumeTouch(dy)
                } else if (touchX < screen.widthPixels / 2) {
                    brightnessTouch(dy)
                }
            } else seekTouch(slope, distance, false)
            MotionEvent.ACTION_UP -> seekTouch(slope, distance, true)
            MotionEvent.ACTION_CANCEL -> touchAction = TOUCH_NONE
        }
        return true
    }

    override fun onSystemUiVisibilityChange(visibility: Int) {
        if (lastSystemVisibility and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION != 0 &&
            visibility and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION == 0) showOverlay()
        lastSystemVisibility = visibility
    }

    private fun seekTouch(slope: Float, distance: Float, finish: Boolean) {
        if (slope > 0.5f || kotlin.math.abs(distance) < 1 || touchAction !in TOUCH_NONE..TOUCH_SEEK) return
        if (touchAction != TOUCH_NONE && touchAction != TOUCH_SEEK) return
        touchAction = TOUCH_SEEK
        val magnitude = (600000 * Math.pow((distance / 8).toDouble(), 4.0) + 3000).coerceAtMost(Int.MAX_VALUE.toDouble())
        var jump = (Math.signum(distance) * magnitude).toInt()
        val current = getCurrentTime()
        if (jump < 0 && current + jump < 0) jump = -current.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (getDuration() > 0) {
            if (finish) seek(jump)
            showPlayerInfo("%s%s (%s)".format(if (jump >= 0) "+" else "", StringUtils.millisToString(jump.toLong()), StringUtils.millisToString(current + jump)))
        }
    }

    private fun volumeTouch(dy: Float) {
        if (touchAction != TOUCH_NONE && touchAction != TOUCH_VOLUME) return
        val manager = audio ?: return
        val delta = -(dy / surfaceRange) * audioMax
        volume += delta
        val level = volume.toInt().coerceIn(0, audioMax)
        if (delta != 0f) {
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
            if (manager.getStreamVolume(AudioManager.STREAM_MUSIC) != level)
                manager.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI)
        }
        touchAction = TOUCH_VOLUME
        showPlayerInfo(getString(R.string.volume) + "\u00a0" + level)
    }

    @Suppress("DEPRECATION")
    private fun initBrightnessTouch() {
        val host = activity ?: return
        val resolver = host.contentResolver
        var brightness = 0.6f
        try {
            if (Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) {
                restoreAutoBrightness = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.System.canWrite(host))
                    Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            } else brightness = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (_: Settings.SettingNotFoundException) {
        } catch (_: SecurityException) {
        }
        host.window.attributes = host.window.attributes.apply { screenBrightness = brightness }
        firstBrightnessGesture = false
    }

    private fun brightnessTouch(dy: Float) {
        if (touchAction != TOUCH_NONE && touchAction != TOUCH_BRIGHTNESS) return
        if (firstBrightnessGesture) initBrightnessTouch()
        touchAction = TOUCH_BRIGHTNESS
        val window = activity?.window ?: return
        val params = window.attributes
        params.screenBrightness = (params.screenBrightness - dy / surfaceRange).coerceIn(0.01f, 1f)
        window.attributes = params
        showPlayerInfo(getString(R.string.brightness) + "\u00a0" + Math.round(params.screenBrightness * 15))
    }

    override fun onErrorEncountered() {
        val host = activity ?: return
        AlertDialog.Builder(host).setTitle(R.string.encountered_error_title)
            .setMessage(R.string.encountered_error).setPositiveButton(R.string.ok) { _, _ -> host.finish() }.show()
    }

    @Suppress("DEPRECATION")
    public override fun showOverlay() {
        val ui = views ?: return
        if (!overlayVisible) {
            updatePlayPauseState()
            AnimUtils.fadeIn(ui.controls)
            AnimUtils.fadeIn(ui.toolbar)
            decor?.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            lastSystemShow = System.currentTimeMillis()
        }
        overlayVisible = true
        handler.removeCallbacks(hideOverlayTask)
        handler.postDelayed(hideOverlayTask, FADE_OUT_OVERLAY)
    }

    @Suppress("DEPRECATION")
    fun hideOverlay() {
        val ui = views ?: return
        if (lastSystemShow + 1000 < System.currentTimeMillis()) {
            AnimUtils.fadeOut(ui.controls)
            AnimUtils.fadeOut(ui.toolbar)
            decor?.systemUiVisibility = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN
            handler.removeCallbacks(hideOverlayTask)
            overlayVisible = false
        }
    }

    override fun showPlayerInfo(info: String) {
        val view = views?.info ?: return
        view.visibility = View.VISIBLE
        view.text = info
        handler.removeCallbacks(hideInfoTask)
        handler.postDelayed(hideInfoTask, FADE_OUT_INFO)
    }

    private fun hidePlayerInfo() {
        val view = views?.info ?: return
        if (view.visibility == View.VISIBLE && context != null)
            view.startAnimation(AnimationUtils.loadAnimation(context, android.R.anim.fade_out))
        view.visibility = View.INVISIBLE
    }

    public override fun updatePlayPauseState() {
        if (!isAdded) return
        val button = views?.play ?: return
        val playing = isPlaying()
        button.setImageResource(if (playing) R.drawable.ic_av_pause else R.drawable.ic_av_play)
        button.contentDescription = getString(if (playing) R.string.pause else R.string.play)
        updateMediaSession()
    }

    private fun updateMediaSession() {
        (activity as? VideoPlayerActivity)?.updateMediaSession(wasPlaybackActive(), getCurrentTime(), getDuration())
    }

    override fun onHardwareAccelerationError() {
        val host = activity ?: return
        if (host.isFinishing) return
        AlertDialog.Builder(host).setTitle(R.string.hardware_acceleration_error_title)
            .setMessage(R.string.hardware_acceleration_error_message)
            .setPositiveButton(R.string.ok) { _, _ -> disableHardwareAcceleration(); loadMedia() }
            .setNegativeButton(R.string.cancel) { _, _ -> host.finish() }.show()
    }

    @Suppress("DEPRECATION")
    override fun showTimedCaptionText(text: Caption?) {
        handler.post {
            val styled = if (text == null) SpannableString("") else SpannableString(Html.fromHtml(text.content))
            styled.getSpans(0, styled.length, ForegroundColorSpan::class.java).forEach(styled::removeSpan)
            views?.subtitles?.text = styled
            displayController?.setSubtitleText(styled)
        }
    }

    private fun setSubtitleRouting(external: Boolean) {
        views?.subtitles?.visibility = if (external) View.INVISIBLE else View.VISIBLE
        displayController?.setSubtitleVisible(external)
    }

    override fun setProgressVisible(visible: Boolean) {
        val progress = views?.progress ?: return
        val target = if (visible) View.VISIBLE else View.GONE
        if (progress.visibility != target) progress.visibility = target
    }

    override fun onProgressChanged(currentTime: Long, duration: Long) {
        val ui = views ?: return
        ui.seek.max = duration.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        ui.seek.progress = currentTime.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        ui.seek.secondaryProgress = 0
        ui.seek.secondaryProgress = getStreamerProgress()
        ui.currentTime.text = StringUtils.millisToString(currentTime)
        ui.length.text = StringUtils.millisToString(duration)
        updateMediaSession()
    }

    override fun onStreamProgress(torrent: Torrent, status: StreamStatus) {
        super.onStreamProgress(torrent, status)
        views?.seek?.secondaryProgress = getStreamerProgress()
    }

    fun enableSubsButton(enabled: Boolean) {
        views?.subtitleButton?.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
    }

    private fun installRepeatedSeek(button: View, direction: Int) {
        button.setOnLongClickListener {
            repeatedSeek?.let(handler::removeCallbacks)
            val task = object : Runnable {
                var step = 10_000
                override fun run() {
                    seek(direction * step)
                    step = (step * 2).coerceAtMost(60_000)
                    handler.postDelayed(this, 500)
                }
            }
            repeatedSeek = task
            handler.post(task)
            true
        }
        button.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                repeatedSeek?.let(handler::removeCallbacks)
                repeatedSeek = null
            }
            false
        }
    }

    override fun supportsTouchLock() = true

    override fun lockTouches() {
        val host = activity ?: return
        val content = host.findViewById<FrameLayout>(android.R.id.content)
        removeUnlockButton()
        hideOverlay()
        val button = android.widget.Button(host).apply {
            setText(R.string.player_unlock_touch)
            setOnClickListener {
                removeUnlockButton()
                showOverlay()
            }
        }
        val params = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
        content.addView(button, params)
        unlockButton = button
    }

    private fun removeUnlockButton() {
        val button = unlockButton ?: return
        (button.parent as? ViewGroup)?.removeView(button)
        unlockButton = null
    }

    override fun onSubtitleStyleChanged() {
        val host = context ?: return
        val subtitle = views?.subtitles ?: return
        subtitle.setTextColor(PrefUtils.get(host, Prefs.SUBTITLE_COLOR, Color.WHITE))
        subtitle.setStrokeColor(PrefUtils.get(host, Prefs.SUBTITLE_STROKE_COLOR, Color.BLACK))
        subtitle.setStrokeWidth(TypedValue.COMPLEX_UNIT_DIP, PrefUtils.get(host, Prefs.SUBTITLE_STROKE_WIDTH, 2))
        subtitle.setBackgroundColor(if (PrefUtils.get(host, SUBTITLE_BACKGROUND, false)) 0x99000000.toInt() else Color.TRANSPARENT)
    }

    override fun startNextEpisode(info: StreamInfo, show: Show) {
        activity?.let { StreamLoadingActivity.startEpisode(it, info, show) }
    }

    override fun launchSourceSwitch(
        selected: StreamInfo, previous: StreamInfo, show: Show?, position: Long, previousPosition: Long, profile: String, paused: Boolean,
    ): Boolean = activity?.let {
        SourceSwitch.launch(it, StreamLoadingActivity::class.java, selected, previous, show, position, previousPosition, profile, paused)
    } ?: false

    override fun updateSubtitleSize(size: Int) {
        val subtitle = views?.subtitles ?: return
        if (size <= 0) subtitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, (getActiveVideoDisplayHeight().coerceAtLeast(1) * 0.05f).let(Math::round).toFloat())
        else subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
        displayController?.setSubtitleSize(size)
    }

    private fun showAudioTrackSelector() {
        val tracks = getAudioTracks()
        if (tracks.isNullOrEmpty()) {
            showPlayerInfo(getString(R.string.no_audio_tracks))
            return
        }
        val names = Array(tracks.size) { index ->
            tracks[index].name?.takeIf { it.isNotEmpty() } ?: getString(R.string.audio_track_number, index + 1)
        }
        val selected = tracks.indexOfFirst { it.id == getSelectedAudioTrack() }.coerceAtLeast(0)
        StringArraySelectorDialogFragment.showSingleChoice(childFragmentManager, R.string.audio_track, names, selected) { dialog, position ->
            if (position in tracks.indices && selectAudioTrack(tracks[position].id)) showPlayerInfo(names[position])
            dialog.dismiss()
        }
    }

    private fun showPlaybackSpeedSelector() {
        val labels = Array(PLAYBACK_SPEEDS.size) { index ->
            String.format(LocaleUtils.getCurrent(), "%.2gx", PLAYBACK_SPEEDS[index]).replace(".00x", "x").replace("0x", "x")
        }
        val selected = PLAYBACK_SPEEDS.indices.minByOrNull { kotlin.math.abs(getPlaybackRate() - PLAYBACK_SPEEDS[it]) } ?: 0
        StringArraySelectorDialogFragment.showSingleChoice(childFragmentManager, R.string.playback_speed, labels, selected) { dialog, position ->
            if (position in PLAYBACK_SPEEDS.indices && setPlaybackRate(PLAYBACK_SPEEDS[position])) showPlayerInfo(labels[position])
            dialog.dismiss()
        }
    }

    private fun openInExternalPlayer() {
        if (!isCurrentProfile()) return
        val info = mCallback?.getInfo()
        if (info == null) {
            showPlayerInfo(getString(R.string.no_external_player))
            return
        }
        val intent = DefaultPlayer.createIntent(info, info.getVideoLocation())?.apply {
            putExtra("from_start", false)
            putExtra("position", getCurrentTime())
        }
        if (DefaultPlayer.start(intent)) pause() else showPlayerInfo(getString(R.string.no_external_player))
    }

    @Suppress("DEPRECATION")
    private fun enterPictureInPicture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && displayController?.isShowingExternalDisplay() != true)
            (activity as? AppCompatActivity)?.enterPictureInPictureMode()
    }

    fun setPictureInPictureMode(inPictureInPictureMode: Boolean) {
        val ui = views ?: return
        if (inPictureInPictureMode) {
            handler.removeCallbacks(hideOverlayTask)
            ui.controls.visibility = View.GONE
            ui.toolbar.visibility = View.GONE
            overlayVisible = false
        } else showOverlay()
    }

    private fun toggleExternalDisplay() {
        val controller = displayController
        val message = when {
            controller == null || !controller.toggle() -> R.string.no_external_display
            controller.isShowingExternalDisplay() -> R.string.external_display_active
            else -> R.string.external_display_primary
        }
        showPlayerInfo(getString(message))
    }

    private fun updatePlayerMenu() { if (isAdded) activity?.invalidateOptionsMenu() }

    override fun startBeamPlayerActivity() {
        if (!isCurrentProfile()) return
        val info = mCallback?.getInfo() ?: return
        val host = activity ?: return
        BeamPlayerActivity.startActivity(host, info, getCurrentTime())
    }

    /** A Presentation owns the secondary surface. Decoder transitions are serialized on the main thread. */
    private inner class ExternalDisplayController(host: Context) : DisplayManager.DisplayListener {
        private val manager = host.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        private var presentation: ExternalVideoPresentation? = null
        private var started = false
        private var switching = false
        private var fallback: Runnable? = null

        fun start() {
            if (started || manager == null) return
            started = true
            manager.registerDisplayListener(this, handler)
            if (activityDisplayId() == Display.DEFAULT_DISPLAY && hasExternalDisplay()) moveToExternalDisplay()
            else updatePlayerMenu()
        }

        fun stop() {
            if (!started) return
            started = false
            manager?.unregisterDisplayListener(this)
            cancelFallback()
            dismissPresentation(false)
            updatePlayerMenu()
        }

        private fun activityDisplayId(): Int =
            activity?.window?.decorView?.display?.displayId ?: Display.DEFAULT_DISPLAY

        private fun externalDisplay(): Display? = manager?.displays?.firstOrNull {
            it.displayId != activityDisplayId() && it.state != Display.STATE_OFF
        }

        fun hasExternalDisplay() = externalDisplay() != null
        fun isShowingExternalDisplay() = presentation != null
        fun setSubtitleText(text: CharSequence) { presentation?.setSubtitleText(text) }
        fun setSubtitleVisible(visible: Boolean) { presentation?.setSubtitleVisible(visible) }
        fun setSubtitleSize(size: Int) { presentation?.setSubtitleSize(size) }

        private fun stopForTransition(): Boolean {
            val resume = wasPlaybackActive()
            return try {
                stopVideoForSurfaceTransition()
                resume
            } catch (_: IllegalStateException) { false }
        }

        private fun subtitleSize(): Int {
            val host = activity ?: return -1
            return if (PrefUtils.get(host, Prefs.SUBTITLE_SIZE_AUTO, false)) -1 else PrefUtils.get(host, Prefs.SUBTITLE_SIZE, 16)
        }

        fun toggle(): Boolean {
            if (!started || switching) return false
            if (presentation != null) {
                dismissPresentation(true)
                return true
            }
            if (!hasExternalDisplay()) {
                updatePlayerMenu()
                return false
            }
            moveToExternalDisplay()
            return presentation != null
        }

        private fun cancelFallback() {
            fallback?.let(handler::removeCallbacks)
            fallback = null
        }

        private fun moveToExternalDisplay() {
            if (switching) return
            val display = externalDisplay()
            if (display == null) {
                dismissPresentation(true)
                return
            }
            if (presentation?.display?.displayId == display.displayId) return
            val host = activity ?: return
            switching = true
            val position = getCurrentTime()
            val resume = stopForTransition()
            dismissPresentation(false)
            switching = true
            detachVideoSurface()
            clearVideoSurface(views?.surface)

            fun restorePrimary() {
                val surface = views?.surface
                if (surface == null) {
                    switching = false
                    return
                }
                attachVideoSurface(surface, position, false, Runnable {
                    reloadMediaForOutputRoute(position, resume, false, Runnable { switching = false })
                })
            }

            try {
                val target = ExternalVideoPresentation(host, display)
                target.show()
                presentation = target
                target.setSubtitleText(views?.subtitles?.text ?: "")
                target.setSubtitleSize(subtitleSize())
                target.setSubtitleVisible(true)
                setSubtitleRouting(true)
                target.window?.setLayout(display.width, display.height)
                val holder = target.videoSurface.holder
                var attached = false
                val ready = Runnable {
                    cancelFallback()
                    switching = false
                }
                fun attachIfReady() {
                    if (attached || presentation !== target || !started || !holder.surface.isValid) return
                    attached = true
                    attachVideoSurface(target.videoSurface, position, false, Runnable {
                        reloadMediaForOutputRoute(position, resume, true, ready)
                    })
                }
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = attachIfReady()
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                        attachIfReady()
                        if (attached && presentation === target && width > 1 && height > 1) changeSurfaceSize(false)
                    }
                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        if (attached && presentation === target) {
                            attached = false
                            detachVideoSurface()
                        }
                    }
                })
                target.videoSurface.post { attachIfReady() }
                fallback = Runnable {
                    if (!attached && presentation === target && started) {
                        target.dismiss()
                        presentation = null
                        setSubtitleRouting(false)
                        restorePrimary()
                    }
                }.also { handler.postDelayed(it, 2000) }
            } catch (_: WindowManager.InvalidDisplayException) {
                presentation = null
                setSubtitleRouting(false)
                restorePrimary()
            }
            updatePlayerMenu()
        }

        private fun dismissPresentation(restorePrimary: Boolean) {
            cancelFallback()
            val position = getCurrentTime()
            val resume = restorePrimary && stopForTransition()
            presentation?.let {
                val oldSurface = it.videoSurface
                detachVideoSurface()
                clearVideoSurface(oldSurface)
                it.dismiss()
            }
            presentation = null
            setSubtitleRouting(false)
            if (restorePrimary && started && views?.surface != null) {
                switching = true
                attachVideoSurface(views?.surface, position, false, Runnable {
                    reloadMediaForOutputRoute(position, resume, false, Runnable { switching = false })
                })
            } else switching = false
            updatePlayerMenu()
        }

        override fun onDisplayAdded(displayId: Int) {
            if (presentation == null && started) moveToExternalDisplay() else updatePlayerMenu()
        }

        override fun onDisplayRemoved(displayId: Int) {
            if (presentation != null) moveToExternalDisplay() else updatePlayerMenu()
        }

        override fun onDisplayChanged(displayId: Int) {
            presentation?.takeIf { it.display.displayId == displayId }?.let {
                it.window?.setLayout(it.display.width, it.display.height)
                it.setSubtitleSize(subtitleSize())
                it.videoSurface.post { changeSurfaceSize(false) }
            }
            updatePlayerMenu()
        }
    }

    private class ExternalVideoPresentation(context: Context, display: Display) : Presentation(context, display) {
        lateinit var videoSurface: SurfaceView
            private set
        private var subtitle: StrokedRobotoTextView? = null

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            val content = FrameLayout(context)
            videoSurface = SurfaceView(context).also {
                content.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            val margin = resources.getDimensionPixelSize(R.dimen.player_subtitles_margin)
            val params = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { setMargins(margin, 0, margin, margin) }
            subtitle = StrokedRobotoTextView(context).also {
                it.gravity = Gravity.CENTER_HORIZONTAL
                it.setTextColor(PrefUtils.get(context, Prefs.SUBTITLE_COLOR, Color.WHITE))
                it.setStrokeColor(PrefUtils.get(context, Prefs.SUBTITLE_STROKE_COLOR, Color.BLACK))
                it.setStrokeWidth(TypedValue.COMPLEX_UNIT_DIP, PrefUtils.get(context, Prefs.SUBTITLE_STROKE_WIDTH, 2))
                it.visibility = View.INVISIBLE
                content.addView(it, params)
            }
            setContentView(content)
            window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        fun setSubtitleText(text: CharSequence) { subtitle?.text = text }
        fun setSubtitleVisible(visible: Boolean) { subtitle?.visibility = if (visible) View.VISIBLE else View.INVISIBLE }
        fun setSubtitleSize(size: Int) {
            val text = subtitle ?: return
            if (size > 0) text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
            else if (videoSurface.height > 1) text.setTextSize(TypedValue.COMPLEX_UNIT_PX, videoSurface.height * 0.05f)
            else videoSurface.post { if (videoSurface.height > 1) setSubtitleSize(-1) }
        }
    }

    companion object {
        private const val MENU_AUDIO_TRACK = 0x7101
        private const val MENU_EXTERNAL_DISPLAY = 0x7102
        private const val MENU_PLAYBACK_SPEED = 0x7103
        private const val MENU_PICTURE_IN_PICTURE = 0x7104
        private const val MENU_OPEN_EXTERNAL = 0x7105
        private const val MENU_LOCAL_DEVICES = 0x7106
        private val PLAYBACK_SPEEDS = floatArrayOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        private const val FADE_OUT_OVERLAY = 5000L
        private const val FADE_OUT_INFO = 1000L
        private const val TOUCH_NONE = 0
        private const val TOUCH_VOLUME = 1
        private const val TOUCH_BRIGHTNESS = 2
        private const val TOUCH_SEEK = 3
    }
}
