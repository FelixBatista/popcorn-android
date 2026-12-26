// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import butter.droid.R
import butter.droid.base.content.preferences.DefaultQuality
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.StreamOptions
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.PrefUtils
import java.util.Locale

/** Shared movie and episode stream picker. All methods run on the UI thread. */
class StreamPicker(
    root: View,
    private val onSelection: (Choice?) -> Unit,
    private val onPlay: (Choice) -> Unit,
    private val onDownload: (Choice) -> Unit,
) {
    data class Choice(val key: String, val torrent: Media.Torrent)

    /** Called once on the first expansion, and again if the user retries a failed request. */
    var onRequestStreams: (() -> Unit)? = null

    private val context = root.context
    private val buttons = root.findViewById<LinearLayout>(R.id.stream_quality_buttons)
    private val size = root.findViewById<SeekBar>(R.id.stream_size_filter)
    private val sizeLabel = root.findViewById<TextView>(R.id.stream_size_label)
    private val list = root.findViewById<LinearLayout>(R.id.stream_list)
    private val play = root.findViewById<ImageButton>(R.id.play_button)
    private var groups: List<StreamOptions.Group> = emptyList()
    private var expanded: String? = null
    private var selected: Choice? = null
    private var visible: List<StreamOptions.Choice> = emptyList()
    private var shown = 0
    private var loaded = false
    private var requested = false
    private var loading = false
    private var loadError = false
    private var lastScrollY = 0
    private var pagePending = false
    private var trackingSize = false
    private var observer: ViewTreeObserver? = null

    private val scrollListener = ViewTreeObserver.OnScrollChangedListener {
        val scroll = parentScroll() ?: return@OnScrollChangedListener
        val y = scroll.scrollY
        val downward = y > lastScrollY
        lastScrollY = y
        if (!downward || pagePending || shown >= visible.size) return@OnScrollChangedListener
        val footer = list.findViewById<View>(R.id.stream_load_more) ?: return@OnScrollChangedListener
        val footerPosition = IntArray(2)
        val scrollPosition = IntArray(2)
        footer.getLocationInWindow(footerPosition)
        scroll.getLocationInWindow(scrollPosition)
        if (footerPosition[1] <= scrollPosition[1] + scroll.height + dp(24)) {
            pagePending = true
            list.post {
                pagePending = false
                if (footer.parent === list && list.isAttachedToWindow) loadNextPage()
            }
        }
    }

    init {
        size.progress = PrefUtils.get(context, Prefs.STREAM_MAX_SIZE_GB, 0).coerceIn(0, size.max)
        size.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                updateSizeLabel()
                if (!fromUser || !trackingSize) {
                    if (fromUser) PrefUtils.save(context, Prefs.STREAM_MAX_SIZE_GB, progress)
                    renderList()
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar) {
                trackingSize = true
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                trackingSize = false
                PrefUtils.save(context, Prefs.STREAM_MAX_SIZE_GB, bar.progress)
                renderList()
            }
        })
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = observeScroll(view)
            override fun onViewDetachedFromWindow(view: View) {
                observer?.takeIf { it.isAlive }?.removeOnScrollChangedListener(scrollListener)
                observer = null
                pagePending = false
            }
        })
        if (root.isAttachedToWindow) observeScroll(root)
        updateSizeLabel()
        render()
    }

    fun setLoading(value: Boolean) {
        loading = value
        if (value) {
            requested = true
            loadError = false
        }
        size.isEnabled = !value
        renderList()
    }

    fun setLoadError() {
        loading = false
        requested = false
        loaded = false
        loadError = true
        size.isEnabled = true
        render()
    }

    fun setChoices(values: Map<String, Media.Torrent>?) {
        groups = StreamOptions.groups(values.orEmpty())
        loaded = true
        requested = true
        loading = false
        loadError = false
        size.isEnabled = true
        render()
    }

    fun current(): Choice? = selected

    private fun observeScroll(view: View) {
        observer?.takeIf { it.isAlive }?.removeOnScrollChangedListener(scrollListener)
        observer = view.viewTreeObserver.also { it.addOnScrollChangedListener(scrollListener) }
        lastScrollY = parentScroll()?.scrollY ?: 0
    }

    private fun parentScroll(): ScrollView? {
        var parent = list.parent
        while (parent != null) {
            if (parent is ScrollView) return parent
            parent = (parent as? View)?.parent
        }
        return null
    }

    private fun requestStreams() {
        val request = onRequestStreams ?: return
        if (requested || loading) return
        requested = true
        loadError = false
        loading = true
        size.isEnabled = false
        renderList()
        request()
    }

    private fun toggle(quality: String) {
        expanded = if (expanded == quality) null else quality
        selected = null
        render()
        if (expanded != null && !loaded && !loading) requestStreams()
    }

    private fun render() {
        renderButtons()
        renderList()
    }

    private fun renderButtons() {
        val qualities = if (loaded && groups.isNotEmpty()) {
            (groups.map { it.quality } + listOfNotNull(expanded)).distinct().sortedWith(
                compareByDescending<String> { it.removeSuffix("p").toIntOrNull() ?: 0 }.thenBy { it }
            )
        } else DEFAULT_QUALITIES
        buttons.removeAllViews()
        DefaultQuality.prioritize(context, qualities) { it }.forEach { quality ->
            val isExpanded = expanded == quality
            val label = displayQuality(quality)
            val button = TextView(context).apply {
                text = label
                textSize = 14f
                setTextColor(color(R.color.text_color))
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(12), 0, dp(10), 0)
                background = roundedBackground(
                    if (isExpanded) color(R.color.accent) else color(R.color.div_white),
                    if (isExpanded) color(R.color.accent) else color(R.color.div_white)
                )
                setCompoundDrawablesRelativeWithIntrinsicBounds(
                    0, 0, if (isExpanded) R.drawable.ic_stream_chevron_up else R.drawable.ic_stream_chevron_down, 0
                )
                compoundDrawablePadding = dp(4)
                contentDescription = context.getString(R.string.stream_watch_quality, label)
                isSelected = isExpanded
                ViewCompat.setStateDescription(
                    this, context.getString(if (isExpanded) R.string.stream_expanded else R.string.stream_collapsed)
                )
                isFocusable = true
                setOnClickListener { toggle(quality) }
            }
            buttons.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) })
        }
    }

    private fun renderList() {
        list.removeAllViews()
        shown = 0
        visible = emptyList()
        val quality = expanded
        if (quality == null) {
            updateSelection(null)
            return
        }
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
        if (!loaded) {
            updateSelection(null)
            return
        }
        val maxBytes = if (size.progress == 0) Long.MAX_VALUE else size.progress * 1024L * 1024 * 1024
        visible = groups.firstOrNull { it.quality == quality }?.choices.orEmpty().filter {
            it.torrent.sizeBytes <= 0L || it.torrent.sizeBytes <= maxBytes
        }
        if (visible.isEmpty()) {
            updateSelection(null)
            list.addView(message(if (groups.isEmpty() || groups.none { it.quality == quality })
                R.string.no_streams_available else R.string.stream_no_matches))
            return
        }
        val current = selected?.takeIf { choice -> visible.any { it.key == choice.key } }
        updateSelection(current ?: visible.first().let { Choice(it.key, it.torrent) })
        loadNextPage()
    }

    private fun loadNextPage() {
        if (shown >= visible.size) return
        list.findViewById<View>(R.id.stream_load_more)?.let(list::removeView)
        val end = minOf(shown + StreamOptions.PAGE_SIZE, visible.size)
        for (index in shown until end) {
            val item = visible[index]
            addRow(Choice(item.key, item.torrent))
        }
        shown = end
        if (shown < visible.size) {
            list.addView(action(R.id.stream_load_more, R.string.stream_load_more) { loadNextPage() })
        }
    }

    private fun addRow(choice: Choice) {
        val torrent = choice.torrent
        val row = LinearLayout(context).apply {
            id = R.id.stream_torrent_row
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), 0, dp(8))
            val attr = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)) {
                setBackgroundResource(attr.resourceId)
            }
            isFocusable = true
            setOnClickListener { select(choice); onPlay(choice) }
        }
        val healthy = StreamOptions.isHealthy(torrent)
        val indicator = View(context).apply {
            id = R.id.stream_health_indicator
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (healthy) 0xff66bb6a.toInt() else 0xffef5350.toInt())
            }
            contentDescription = context.getString(if (healthy) R.string.health_good else R.string.health_bad)
        }
        row.addView(indicator, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(10) })
        val details = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        details.addView(TextView(context).apply {
            text = torrent.name?.takeIf(String::isNotEmpty)
                ?: torrent.file?.takeUnless { it.isEmpty() || it.startsWith("__pct_file_index:") }
                ?: choice.key
            setTextColor(color(R.color.text_color))
            textSize = 14f
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        })
        details.addView(TextView(context).apply {
            text = metadata(torrent)
            setTextColor(color(R.color.secondary_text_color))
            textSize = 12f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        row.addView(ImageButton(context).apply {
            setImageResource(R.drawable.ic_action_download)
            setBackgroundResource(R.drawable.selectable_background)
            contentDescription = context.getString(R.string.download)
            setOnClickListener { select(choice); onDownload(choice) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        list.addView(View(context).apply { setBackgroundColor(color(R.color.div_white)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
    }

    private fun select(choice: Choice) = updateSelection(choice)

    private fun updateSelection(choice: Choice?) {
        selected = choice
        play.isEnabled = choice != null
        play.alpha = if (choice == null) 0.45f else 1f
        onSelection(choice)
    }

    private fun displayQuality(quality: String): String = when (quality) {
        "4320p" -> "8K"
        "2160p" -> "4K"
        "1440p" -> "2K"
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
        setPadding(0, dp(16), 0, dp(16))
    }

    private fun action(viewId: Int, resource: Int, click: () -> Unit) = TextView(context).apply {
        id = viewId
        setText(resource)
        setTextColor(color(R.color.text_color))
        gravity = Gravity.CENTER
        minHeight = dp(48)
        isFocusable = true
        val attr = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)) {
            setBackgroundResource(attr.resourceId)
        }
        setOnClickListener { click() }
    }

    private fun metadata(torrent: Media.Torrent): String {
        val bytes = torrent.sizeBytes
        val sizeText = when {
            bytes <= 0 -> context.getString(R.string.stream_size_unknown)
            bytes >= 1024L * 1024 * 1024 -> String.format(Locale.getDefault(), "%.2f GB", bytes / (1024.0 * 1024 * 1024))
            else -> String.format(Locale.getDefault(), "%.0f MB", bytes / (1024.0 * 1024))
        }
        return listOf(
            context.getString(R.string.stream_seed_count, torrent.seeds ?: 0),
            context.getString(R.string.stream_peer_count, torrent.peers ?: 0),
            sizeText,
            torrent.source?.takeIf(String::isNotEmpty) ?: "Torrentio"
        ).joinToString(" • ")
    }

    private fun roundedBackground(fill: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(22).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
    private fun color(resource: Int) = ContextCompat.getColor(context, resource)

    private companion object {
        val DEFAULT_QUALITIES = listOf("2160p", "1440p", "1080p", "720p", "480p", "Other")
    }
}
