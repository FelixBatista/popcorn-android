// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.ui

import android.content.Context
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.ProgressBar
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import butter.droid.R
import butter.droid.base.content.preferences.DefaultQuality
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.StreamOptions
import butter.droid.base.providers.media.models.Media
import butter.droid.base.ui.AdaptiveResolutionInfoButton
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StreamRecommendations
import java.util.Locale

/** Shared movie and episode stream picker. All methods run on the UI thread. */
class StreamPicker(
    private val root: View,
    private val onSelection: (Choice?) -> Unit,
    private val onPlay: (Choice) -> Unit,
    private val canUseStream: () -> Boolean = { true },
    private val originalLanguage: String? = null,
    private val onDownload: (Choice) -> Unit,
) {
    data class Choice(val key: String, val torrent: Media.Torrent, val automatic: Boolean = false)

    /** Called once on the first opening, and again if the user retries a failed request. */
    var onRequestStreams: (() -> Unit)? = null

    /** The currently open, anchored menu, if any. */
    var activeDropdown: PopupWindow? = null
        private set

    private val context = root.context
    private val buttons = root.findViewById<LinearLayout>(R.id.stream_quality_buttons)
    private val resolutionInfo = AdaptiveResolutionInfoButton(context).apply { selectableBackground(this) }
    private val space = root.findViewById<View>(R.id.stream_dropdown_space)
    private val size = root.findViewById<SeekBar>(R.id.stream_size_filter)
    private val sizeLabel = root.findViewById<TextView>(R.id.stream_size_label)
    private val play = root.findViewById<ImageButton>(R.id.play_button)
    private var groups: List<StreamOptions.Group> = emptyList()
    private var expanded: String? = null
    private var selected: Choice? = null
    private var visible: List<StreamOptions.Choice> = emptyList()
    private var recommended: StreamOptions.Choice? = null
    private var automaticQuality: String? = null
    private var pendingPlay = false
    private var preparation: AlertDialog? = null
    private var shown = 0
    private var loaded = false
    private var requested = false
    private var loading = false
    private var loadError = false
    private var trackingSize = false
    private var pendingPage = false
    private var pendingLayout: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var layoutObserver: ViewTreeObserver? = null
    private var dropdownList: LinearLayout? = null
    private var dropdownAnchor: View? = null
    private var maxDropdownHeight = 0
    private var reservedHeight = 0

    init {
        size.progress = PrefUtils.get(context, Prefs.STREAM_MAX_SIZE_GB, 0).coerceIn(0, size.max)
        size.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                updateSizeLabel()
                if (!fromUser || !trackingSize) {
                    if (fromUser) PrefUtils.save(context, Prefs.STREAM_MAX_SIZE_GB, progress)
                    renderDropdown()
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar) { trackingSize = true }
            override fun onStopTrackingTouch(bar: SeekBar) {
                trackingSize = false
                PrefUtils.save(context, Prefs.STREAM_MAX_SIZE_GB, bar.progress)
                renderDropdown()
            }
        })
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                closeDropdown(refreshButtons = false)
                pendingPlay = false
                preparation?.dismiss()
                preparation = null
            }
        })
        updateSizeLabel()
        syncButtons()
        updateSelection(null)
    }

    fun setLoading(value: Boolean) {
        loading = value
        if (value) {
            requested = true
            loadError = false
        }
        size.isEnabled = !value
        updateSelection(selected)
        renderDropdown()
    }

    fun setLoadError() {
        loading = false
        requested = false
        loaded = false
        loadError = true
        size.isEnabled = true
        val wasPlaying = pendingPlay
        pendingPlay = false
        preparation?.dismiss()
        preparation = null
        updateSelection(null)
        if (wasPlaying) Toast.makeText(context, R.string.no_streams_available, Toast.LENGTH_SHORT).show()
        renderDropdown()
    }

    fun setChoices(values: Map<String, Media.Torrent>?) {
        if (!canUseStream()) {
            updateSelection(null)
            closeDropdown()
            return
        }
        groups = StreamOptions.groups(values.orEmpty())
        loaded = true
        requested = true
        loading = false
        loadError = false
        size.isEnabled = true
        val candidates = groups.flatMap { it.choices }
        val best = StreamRecommendations.recommended(context, candidates, { it.torrent }, { it.key }, originalLanguage)
        automaticQuality = best?.let { StreamOptions.resolution(it.key) ?: it.torrent.quality }
        syncButtons()
        if (selected == null) updateSelection(best?.let { Choice(it.key, it.torrent, automatic = true) })
        if (pendingPlay) {
            pendingPlay = false
            preparation?.dismiss()
            preparation = null
            val choice = best?.let { Choice(it.key, it.torrent, automatic = true) }
            if (choice != null && canUseStream()) onPlay(choice)
            else Toast.makeText(context, R.string.no_streams_available, Toast.LENGTH_SHORT).show()
            return
        }
        renderDropdown()
    }

    fun current(): Choice? = selected.takeIf { canUseStream() }

    /** Start the recommended source after discovery, without requiring a second tap. */
    fun playOrLoad() {
        if (!canUseStream()) return
        current()?.let { onPlay(it); return }
        if (loaded) {
            Toast.makeText(context, R.string.no_streams_available, Toast.LENGTH_SHORT).show()
            return
        }
        if (pendingPlay) return
        pendingPlay = true
        preparation = AlertDialog.Builder(context)
            .setTitle(R.string.adaptive_preparing)
            .setView(ProgressBar(context))
            .setNegativeButton(android.R.string.cancel) { _, _ -> pendingPlay = false }
            .setOnCancelListener { pendingPlay = false }
            .show()
        requestStreams()
    }

    private fun requestStreams() {
        if (!canUseStream()) return
        val request = onRequestStreams ?: run { setLoadError(); return }
        if (requested || loading) return
        requested = true
        loadError = false
        loading = true
        size.isEnabled = false
        renderDropdown()
        request()
    }

    private fun openDropdown(quality: String, anchor: View) {
        if (!canUseStream()) return
        if (expanded == quality) {
            closeDropdown()
            return
        }
        closeDropdown(refreshButtons = false)
        expanded = quality
        syncButtons()
        updateSelection(null)

        val frame = visibleFrame(anchor)
        val width = minOf(dp(340), (frame.width() - dp(16)).coerceAtLeast(dp(120)))
        maxDropdownHeight = minOf(dp(320), (frame.height() * 0.55f).toInt().coerceAtLeast(dp(96)))
        val height = maxDropdownHeight
        val list = LinearLayout(context).apply {
            id = R.id.stream_list
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        dropdownList = list
        val scroll = object : ScrollView(context) {
            override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
                super.onScrollChanged(l, t, oldl, oldt)
                val child = getChildAt(0) ?: return
                if (t <= oldt || pendingPage || shown >= visible.size || child.height - (t + this.height) > dp(64)) return
                pendingPage = true
                post {
                    pendingPage = false
                    if (dropdownList === list) loadNextPage()
                }
            }
        }.apply {
            id = R.id.stream_dropdown_scroll
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            addView(list)
        }
        val popup = PopupWindow(scroll, width, height, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(roundedBackground(color(R.color.bg_dark), color(R.color.div_white), 12))
            elevation = dp(8).toFloat()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setTouchModal(false)
        }
        activeDropdown = popup
        dropdownAnchor = anchor
        popup.setOnDismissListener {
            if (activeDropdown === popup) closeDropdown()
        }
        renderDropdown()
        if (!loaded && !loading) requestStreams()
    }

    /** Reserve space in the page so even a low anchor can open downward. */
    private fun reserveAndShow(popup: PopupWindow, anchor: View, height: Int) {
        removePendingLayout()
        val observer = root.viewTreeObserver
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            removePendingLayout()
            if (activeDropdown !== popup || !anchor.isAttachedToWindow || !root.isAttachedToWindow) {
                if (activeDropdown === popup) closeDropdown()
                return@OnGlobalLayoutListener
            }
            val scroll = parentScroll()
            var frame = visibleFrame(anchor)
            var position = IntArray(2).also(anchor::getLocationOnScreen)
            val overflow = position[1] + anchor.height + height + dp(4) - frame.bottom
            if (overflow > 0) scroll?.scrollBy(0, overflow)
            frame = visibleFrame(anchor)
            position = IntArray(2).also(anchor::getLocationOnScreen)
            val below = frame.bottom - position[1] - anchor.height - dp(2)
            if (below <= 0) {
                closeDropdown()
                return@OnGlobalLayoutListener
            }
            val actualHeight = minOf(height, below)
            val left = (position[0] - dp(4)).coerceIn(
                frame.left + dp(4), (frame.right - popup.width - dp(4)).coerceAtLeast(frame.left + dp(4))
            )
            try {
                if (popup.isShowing) {
                    popup.update(anchor, left - position[0], 0, popup.width, actualHeight)
                } else {
                    popup.height = actualHeight
                    popup.showAsDropDown(anchor, left - position[0], 0, Gravity.LEFT)
                }
            } catch (_: WindowManager.BadTokenException) {
                closeDropdown()
            }
        }
        layoutObserver = observer
        pendingLayout = listener
        observer.addOnGlobalLayoutListener(listener)
        reservedHeight = height
        space.layoutParams = space.layoutParams.apply { this.height = height + dp(16) }
        space.visibility = View.VISIBLE
        space.requestLayout()
    }

    private fun removePendingLayout() {
        val listener = pendingLayout
        if (listener != null) {
            layoutObserver?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(listener)
        }
        pendingLayout = null
        layoutObserver = null
    }

    private fun closeDropdown(refreshButtons: Boolean = true) {
        val popup = activeDropdown ?: return
        activeDropdown = null
        expanded = null
        dropdownList = null
        dropdownAnchor = null
        reservedHeight = 0
        visible = emptyList()
        recommended = null
        shown = 0
        pendingPage = false
        removePendingLayout()
        if (popup.isShowing) popup.dismiss()
        space.visibility = View.GONE
        updateButtonStates()
        if (refreshButtons) syncButtons()
    }

    private fun parentScroll(): ScrollView? {
        var parent = space.parent
        while (parent != null) {
            if (parent is ScrollView) return parent
            parent = (parent as? View)?.parent
        }
        return null
    }

    private fun visibleFrame(anchor: View): Rect = Rect().also {
        anchor.getWindowVisibleDisplayFrame(it)
        if (it.isEmpty) it.set(0, 0, context.resources.displayMetrics.widthPixels, context.resources.displayMetrics.heightPixels)
    }

    /** Keep existing header views attached while a popup is anchored to one of them. */
    private fun syncButtons() {
        val qualities = if (loaded && groups.isNotEmpty()) groups.map { it.quality } else DEFAULT_QUALITIES
        val visibleQualities = (listOf(ALL, AUTO) + qualities + listOfNotNull(expanded)).distinct()
        val ordered = listOf(ALL, AUTO) + DefaultQuality.prioritize(context, visibleQualities.filterNot { it == AUTO || it == ALL }) { it }
        val existing = (0 until buttons.childCount).mapNotNull { buttons.getChildAt(it).tag as? String }.toSet()
        for (index in 0 until buttons.childCount) {
            val button = buttons.getChildAt(index)
            if (button === resolutionInfo) continue
            val quality = button.tag as? String
            button.visibility = if (quality != null && quality in visibleQualities) View.VISIBLE else View.GONE
        }
        ordered.filterNot { it in existing }.forEach { quality ->
            val button = TextView(context).apply {
                tag = quality
                text = when (quality) {
                    ALL -> context.getString(butter.droid.base.R.string.adaptive_all_versions)
                    AUTO -> automaticLabel()
                    else -> displayQuality(quality)
                }
                textSize = 14f
                setTextColor(color(R.color.text_color))
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(12), 0, dp(10), 0)
                compoundDrawablePadding = dp(4)
                contentDescription = context.getString(R.string.stream_watch_quality, displayQuality(quality))
                isFocusable = true
                setOnClickListener { openDropdown(quality, this) }
            }
            buttons.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) })
        }
        updateButtonStates()
    }

    private fun updateButtonStates() {
        buttons.removeView(resolutionInfo)
        for (index in 0 until buttons.childCount) {
            val button = buttons.getChildAt(index) as? TextView ?: continue
            val isExpanded = button.tag == expanded
            if (button.tag == AUTO) button.text = automaticLabel()
            button.background = roundedBackground(
                if (isExpanded) color(R.color.accent) else color(R.color.div_white),
                if (isExpanded) color(R.color.accent) else color(R.color.div_white), 22
            )
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(
                0, 0, if (isExpanded) R.drawable.ic_stream_chevron_up else R.drawable.ic_stream_chevron_down, 0
            )
            button.isSelected = isExpanded
            ViewCompat.setStateDescription(button,
                context.getString(if (isExpanded) R.string.stream_expanded else R.string.stream_collapsed))
        }
        val target = expanded ?: AUTO
        if (!loaded || target == ALL) return
        val index = (0 until buttons.childCount).firstOrNull { buttons.getChildAt(it).tag == target } ?: return
        val height = if (target == AUTO) null else StreamOptions.resolution(target)?.removeSuffix("p")?.toIntOrNull()
        resolutionInfo.bind(height, StreamRecommendations.profile(context, originalLanguage)) {
            val candidates = groups.flatMap { it.choices }
            StreamRecommendations.decision(context, candidates, { it.torrent }, { it.key }, originalLanguage).reason
        }
        buttons.addView(resolutionInfo, index + 1, LinearLayout.LayoutParams(dp(48), dp(44)).apply { marginEnd = dp(8) })
    }

    private fun renderDropdown() {
        renderDropdownContents()
        resizeDropdown()
    }

    private fun renderDropdownContents() {
        if (!canUseStream()) {
            updateSelection(null)
            closeDropdown()
            return
        }
        val list = dropdownList ?: return
        val quality = expanded ?: return
        list.removeAllViews()
        shown = 0
        visible = emptyList()
        if (loading) {
            updateSelection(null)
            list.addView(message(R.string.loading))
            return
        }
        if (loadError) {
            updateSelection(null)
            list.addView(action(R.id.stream_retry, R.string.stream_retry) { requestStreams() })
            return
        }
        if (!loaded) return
        val maxBytes = if (size.progress == 0) Long.MAX_VALUE else size.progress * 1024L * 1024 * 1024
        val candidates = (if (quality == AUTO || quality == ALL) groups.flatMap { it.choices }
            else groups.firstOrNull { it.quality == quality }?.choices.orEmpty()).filter {
            it.torrent.sizeBytes <= 0L || it.torrent.sizeBytes <= maxBytes
        }
        // The provider key also carries the audio language for movie sources.
        val label: (StreamOptions.Choice) -> String = { it.key }
        recommended = StreamRecommendations.recommended(context, candidates, { it.torrent }, label, originalLanguage)
        visible = StreamRecommendations.order(context, candidates, { it.torrent }, label, originalLanguage)
        if (visible.isEmpty()) {
            updateSelection(null)
            list.addView(message(if (groups.none { it.quality == quality })
                R.string.no_streams_available else R.string.stream_no_matches))
            return
        }
        val current = selected?.takeIf { choice -> visible.any { it.key == choice.key } }
        updateSelection(current ?: recommended?.let { Choice(it.key, it.torrent, automatic = quality == AUTO) })
        loadNextPage()
    }

    private fun loadNextPage() {
        val list = dropdownList ?: return
        if (shown >= visible.size) return
        list.findViewById<View>(R.id.stream_load_more)?.let(list::removeView)
        val end = minOf(shown + StreamOptions.PAGE_SIZE, visible.size)
        for (index in shown until end) {
            val item = visible[index]
            addRow(list, Choice(item.key, item.torrent), expanded.orEmpty())
        }
        shown = end
        if (shown < visible.size) {
            list.addView(action(R.id.stream_load_more, R.string.stream_load_more) { loadNextPage() })
        }
        resizeDropdown()
    }

    /** Match short lists and loading states to their content, while capping long lists. */
    private fun resizeDropdown() {
        val popup = activeDropdown ?: return
        val anchor = dropdownAnchor ?: return
        val list = dropdownList ?: return
        val width = View.MeasureSpec.makeMeasureSpec(popup.width, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        list.measure(width, height)
        val desired = list.measuredHeight.coerceIn(dp(48), maxDropdownHeight)
        if (desired != reservedHeight) reserveAndShow(popup, anchor, desired)
    }

    private fun addRow(list: LinearLayout, choice: Choice, quality: String) {
        val torrent = choice.torrent
        val row = LinearLayout(context).apply {
            id = R.id.stream_torrent_row
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(4), dp(6), 0, dp(6))
            selectableBackground(this)
            isFocusable = true
            setOnClickListener {
                if (!canUseStream()) {
                    updateSelection(null)
                    closeDropdown()
                    return@setOnClickListener
                }
                if (!StreamRecommendations.isCompatible(context, choice.torrent, choice.key)) {
                    Toast.makeText(context, R.string.no_streams_available, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                updateSelection(choice)
                closeDropdown()
                onPlay(choice)
            }
        }
        val indicator = View(context).apply {
            id = R.id.stream_health_indicator
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (StreamOptions.isHealthy(torrent)) 0xff66bb6a.toInt() else 0xffef5350.toInt())
            }
            contentDescription = context.getString(
                if (StreamOptions.isHealthy(torrent)) R.string.health_good else R.string.health_bad
            )
        }
        row.addView(indicator, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(8) })
        val details = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        details.addView(TextView(context).apply {
            text = torrent.name?.takeIf(String::isNotEmpty)
                ?: torrent.file?.takeUnless { it.isEmpty() || it.startsWith("__pct_file_index:") }
                ?: choice.key
            setTextColor(color(R.color.text_color))
            textSize = 14f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        details.addView(TextView(context).apply {
            val details = metadata(torrent)
            text = if (recommended?.key == choice.key) context.getString(R.string.plan3_recommended) + " · " + details
                else details
            setTextColor(color(R.color.secondary_text_color))
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(ImageButton(context).apply {
            setImageResource(R.drawable.ic_action_download)
            setBackgroundResource(R.drawable.selectable_background)
            contentDescription = context.getString(R.string.download)
            setOnClickListener {
                if (!canUseStream()) {
                    updateSelection(null)
                    closeDropdown()
                    return@setOnClickListener
                }
                updateSelection(choice)
                onDownload(choice)
            }
        }, LinearLayout.LayoutParams(dp(36), dp(44)))
        row.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(TextView(context).apply {
                id = R.id.stream_seed_count_label
                text = torrent.seeds?.takeIf { it >= 0 }?.let { context.getString(R.string.stream_seed_count, it) } ?: "?"
                setTextColor(color(R.color.text_color))
                textSize = 13f
                gravity = Gravity.END
                maxLines = 1
            })
            addView(TextView(context).apply {
                text = StreamOptions.resolution(choice.key)?.let(::displayQuality)
                    ?: torrent.quality?.let(::displayQuality) ?: displayQuality(quality)
                setTextColor(color(R.color.secondary_text_color))
                textSize = 12f
                gravity = Gravity.END
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(4)
        })
        list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        list.addView(View(context).apply { setBackgroundColor(color(R.color.div_white)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
    }

    private fun updateSelection(choice: Choice?) {
        selected = choice
        play.isEnabled = choice != null || (!loaded && !loading)
        play.alpha = if (play.isEnabled) 1f else 0.45f
        onSelection(choice)
    }

    private fun automaticLabel(): String {
        val quality = automaticQuality
        if (quality != null) return context.getString(R.string.adaptive_quality, displayQuality(quality))
        if (loaded) return context.getString(R.string.adaptive_quality, context.getString(R.string.adaptive_panel_unknown))
        return StreamRecommendations.automaticLabel(context)
    }

    private fun displayQuality(quality: String): String = when (quality) {
        "4320p" -> "8K"
        "2160p" -> "4K"
        "1440p" -> "2K"
        ALL -> context.getString(butter.droid.base.R.string.adaptive_all_versions)
        AUTO -> context.getString(R.string.adaptive_automatic)
        "Other" -> context.getString(R.string.stream_other_quality)
        else -> quality
    }

    private fun updateSizeLabel() {
        sizeLabel.text = if (size.progress == 0) context.getString(R.string.stream_size_any)
            else context.getString(R.string.stream_size_gb, size.progress)
    }

    private fun message(resource: Int) = TextView(context).apply {
        setText(resource)
        setTextColor(color(R.color.secondary_text_color))
        setPadding(dp(8), dp(16), dp(8), dp(16))
    }

    private fun action(viewId: Int, resource: Int, click: () -> Unit) = TextView(context).apply {
        id = viewId
        setText(resource)
        setTextColor(color(R.color.text_color))
        gravity = Gravity.CENTER
        minHeight = dp(48)
        isFocusable = true
        selectableBackground(this)
        setOnClickListener { click() }
    }

    private fun selectableBackground(view: View) {
        val attr = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)) {
            view.setBackgroundResource(attr.resourceId)
        }
    }

    private fun metadata(torrent: Media.Torrent): String {
        val bytes = torrent.sizeBytes
        val sizeText = when {
            bytes <= 0 -> context.getString(R.string.stream_size_unknown)
            bytes >= 1024L * 1024 * 1024 -> String.format(Locale.getDefault(), "%.2f GB", bytes / (1024.0 * 1024 * 1024))
            else -> String.format(Locale.getDefault(), "%.0f MB", bytes / (1024.0 * 1024))
        }
        return listOf(
            context.getString(R.string.stream_peer_count, torrent.peers ?: 0),
            sizeText,
            torrent.source?.takeIf(String::isNotEmpty) ?: "Torrentio"
        ).joinToString(" • ")
    }

    private fun roundedBackground(fill: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
    private fun color(resource: Int) = ContextCompat.getColor(context, resource)

    private companion object {
        const val ALL = "__all__"
        const val AUTO = "__auto__"
        val DEFAULT_QUALITIES = listOf("2160p", "1440p", "1080p", "720p", "480p", "Other")
    }
}
