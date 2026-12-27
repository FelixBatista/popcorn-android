// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import butter.droid.base.content.preferences.DefaultQuality
import butter.droid.base.providers.media.StreamOptions
import butter.droid.base.providers.media.models.Media
import butter.droid.base.ui.AdaptiveResolutionInfoButton
import butter.droid.base.utils.StreamRecommendations
import butter.droid.tv.R
import okhttp3.Call

/** A remote-friendly dropdown for each resolution. Requests start when a dropdown opens. */
class TVStreamPicker(
    private val host: Activity,
    private val title: CharSequence,
    initialStreams: Map<String, Media.Torrent>? = null,
    private val onRequest: (TVStreamPicker) -> Call?,
    private val canPlay: () -> Boolean = { true },
    private val originalLanguage: String? = null,
    private val onPlay: (StreamOptions.Choice) -> Unit,
) {
    private var groups = if (canPlay()) initialStreams?.takeIf { it.isNotEmpty() }?.let(::recommendedGroups) else null
    private var selected: String? = null
    private var loading = false
    private var failed = false
    private var allSources = false
    private var autoPending = false
    private var closed = false
    private var request: Call? = null
    private var visibleCount = 0
    private var choices: List<StreamOptions.Choice> = emptyList()
    private var dialog: AlertDialog? = null
    private var list: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var popupWidth = 0
    private var popupMaxHeight = 0
    private val buttons = linkedMapOf<String, TextView>()
    private var infoButton: AdaptiveResolutionInfoButton? = null
    private val qualityBar = LinearLayout(host).apply {
        id = R.id.tv_stream_quality_buttons
        orientation = LinearLayout.HORIZONTAL
    }

    private fun recommendedGroups(streams: Map<String, Media.Torrent>): List<StreamOptions.Group> =
        StreamOptions.groups(streams).map { group ->
            group.copy(choices = StreamRecommendations.order(host, group.choices, { it.torrent }, { it.key }, originalLanguage))
        }

    /** Close stale UI and cancel its request as soon as its profile is no longer authorized. */
    private fun allowed(): Boolean {
        if (closed) return false
        if (!host.isFinishing && !host.isDestroyed && canPlay()) return true
        dismiss()
        return false
    }

    /** The currently open dropdown, if any. Its content contains the torrent rows. */
    var activeDropdown: PopupWindow? = null
        private set

    /** Resolve the title once and start its recommended source without another selection. */
    fun playAutomatic() {
        if (!allowed()) return
        val available = groups?.flatMap { it.choices }
        if (available != null) {
            val best = StreamRecommendations.recommended(host, available, { it.torrent }, { it.key }, originalLanguage)
            if (best == null) {
                AlertDialog.Builder(host).setMessage(butter.droid.base.R.string.adaptive_no_automatic_source)
                    .setPositiveButton(butter.droid.base.R.string.adaptive_all_versions) { _, _ ->
                        if (dialog == null) showAll()
                    }.setNegativeButton(android.R.string.cancel, null).show()
            } else {
                dismiss()
                onPlay(best.copy(automatic = true))
            }
        } else {
            autoPending = true
            showAll()
        }
    }

    /** Shows resolution headers for an episode. Each header opens its own dropdown. */
    fun show(initialQuality: String? = null): AlertDialog? {
        if (!allowed() || dialog != null) return null
        updateQualityButtons()
        val content = HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(qualityBar)
        }
        val current = AlertDialog.Builder(host)
            .setTitle(title)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog = current
        current.setOnDismissListener {
            if (dialog === current) {
                dialog = null
                dismiss()
            }
        }
        current.show()
        current.window?.setLayout(
            minOf((host.resources.displayMetrics.widthPixels * 0.9).toInt(), dp(900)),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        val targetQuality = initialQuality ?: ALL
        val target = buttons[targetQuality]
        target?.requestFocus()
        if (target != null) {
            qualityBar.post {
                if (!closed && dialog === current && current.isShowing) {
                    buttons[targetQuality]?.let { showAt(targetQuality, it) }
                }
            }
        }
        return current
    }

    /** Loads the actual available resolutions, including nonstandard ones. */
    fun showAll(): AlertDialog? {
        allSources = true
        val current = show() ?: return null
        if (groups == null) requestStreams()
        return current
    }

    /** Opens the dropdown below an existing resolution header, such as a movie action. */
    fun showAt(quality: String, anchor: View): Boolean {
        if (!allowed() || !anchor.isAttachedToWindow) return false
        if (anchor.height == 0) {
            anchor.post { if (!closed) showAt(quality, anchor) }
            return true
        }
        activeDropdown?.let { previous ->
            previous.setOnDismissListener(null)
            previous.dismiss()
        }
        activeDropdown = null
        selected = quality
        updateSelection()

        val frame = Rect()
        anchor.getWindowVisibleDisplayFrame(frame)
        val position = IntArray(2)
        anchor.getLocationOnScreen(position)
        if (frame.isEmpty) frame.set(0, 0, host.resources.displayMetrics.widthPixels, host.resources.displayMetrics.heightPixels)
        var below = frame.bottom - position[1] - anchor.height - dp(8)
        if (below < dp(120)) {
            anchor.requestRectangleOnScreen(Rect(0, 0, anchor.width, anchor.height + dp(200)), true)
            anchor.getLocationOnScreen(position)
            below = frame.bottom - position[1] - anchor.height - dp(8)
        }
        popupWidth = minOf(dp(420), frame.width()).coerceAtLeast(1)
        popupMaxHeight = minOf(dp(380), below).coerceAtLeast(1)
        val x = (position[0].coerceIn(frame.left, (frame.right - popupWidth).coerceAtLeast(frame.left)) - position[0])

        val rows = LinearLayout(host).apply {
            id = R.id.tv_stream_rows
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val scrolling = object : ScrollView(host) {
            override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
                super.onScrollChanged(l, t, oldl, oldt)
                if (t > oldt && scroll === this && t + height >= rows.bottom - dp(48)) {
                    post { if (scroll === this) appendPage() }
                }
            }

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN &&
                    (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                ) {
                    val direction = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                    navigateHeader(anchor, quality, direction)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            id = R.id.tv_stream_dropdown
            isVerticalScrollBarEnabled = true
            addView(rows)
        }
        list = rows
        scroll = scrolling
        val popup = PopupWindow(scrolling, popupWidth, minOf(dp(64), popupMaxHeight), true).apply {
            setBackgroundDrawable(rounded(Color.rgb(36, 38, 48)))
            isOutsideTouchable = true
            isClippingEnabled = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            elevation = dp(8).toFloat()
        }
        activeDropdown = popup
        popup.setOnDismissListener {
            if (activeDropdown === popup) {
                activeDropdown = null
                list = null
                scroll = null
                if (!allowed()) return@setOnDismissListener
                val focus = buttons.entries.firstOrNull { it.value.hasFocus() }?.key ?: selected
                selected = null
                updateSelection()
                if (dialog?.isShowing != true) {
                    cancelRequest()
                    closed = true
                } else {
                    updateQualityButtons()
                    focus?.let { buttons[it]?.requestFocus() }
                }
            }
        }
        popup.showAsDropDown(anchor, x, 0, Gravity.START)
        if (groups == null && !loading && !failed) requestStreams() else render()
        return true
    }

    /** Called on the main thread after a request succeeds. */
    fun setStreams(streams: Map<String, Media.Torrent>) {
        if (!allowed()) return
        if (streams.isEmpty()) {
            setError()
            return
        }
        groups = recommendedGroups(streams)
        request = null
        loading = false
        failed = false
        if (autoPending) {
            autoPending = false
            playAutomatic()
            return
        }
        if (activeDropdown == null) updateQualityButtons() else render()
    }

    /** Called on the main thread after a request fails. */
    fun setError() {
        if (!allowed()) return
        request = null
        loading = false
        failed = true
        autoPending = false
        if (allSources && activeDropdown == null) updateQualityButtons()
        render()
    }

    fun dismiss() {
        closed = true
        groups = null
        cancelRequest()
        activeDropdown?.dismiss()
        activeDropdown = null
        val current = dialog
        dialog = null
        current?.dismiss()
        list = null
        scroll = null
    }

    private fun cancelRequest() {
        request?.cancel()
        request = null
        loading = false
    }

    private fun requestStreams() {
        if (!allowed() || loading) return
        loading = true
        failed = false
        if (allSources && activeDropdown == null) updateQualityButtons()
        render()
        if (!allowed()) return
        val call = try {
            onRequest(this)
        } catch (_: Exception) {
            setError()
            null
        }
        // Cached results and validation failures can invoke the callback synchronously.
        if (!allowed()) call?.cancel()
        else if (loading) request = call
    }

    private fun navigateHeader(anchor: View, quality: String, direction: Int) {
        if (!allowed()) return
        val headers = buttons.entries.toList()
        val index = headers.indexOfFirst { it.key == quality }
        val next = if (index >= 0) headers.getOrNull(index + direction) else null
        activeDropdown?.dismiss()
        if (next != null) {
            // Dismissal can rebuild the headers. Resolve the new view after it completes.
            qualityBar.post {
                if (!allowed()) return@post
                buttons[next.key]?.let { it.requestFocus(); showAt(next.key, it) }
            }
        } else {
            anchor.post {
                anchor.focusSearch(if (direction < 0) View.FOCUS_LEFT else View.FOCUS_RIGHT)?.requestFocus()
            }
        }
    }

    private fun updateQualityButtons() {
        val available = groups?.map { it.quality } ?: DEFAULT_QUALITIES
        val qualities = listOf(ALL) + DefaultQuality.prioritize(host, available) { it }
        qualityBar.removeAllViews()
        buttons.clear()
        qualities.forEach { quality ->
            val button = TextView(host).apply {
                tag = quality
                textSize = 16f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(15), dp(8), dp(15), dp(8))
                isFocusable = true
                isClickable = true
                background = focusBackground()
                setOnClickListener { showAt(quality, this) }
            }
            buttons[quality] = button
            qualityBar.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) })
        }
        val automatic = groups.orEmpty().flatMap { it.choices }.let { choices ->
            StreamRecommendations.recommended(host, choices, { it.torrent }, { it.key }, originalLanguage)
        }
        val automaticHeight = automatic?.let { StreamOptions.resolution(it.key) ?: it.torrent.quality }
        qualityBar.addView(TextView(host).apply {
            text = if (automaticHeight != null) host.getString(butter.droid.base.R.string.adaptive_quality,
                qualityLabel(host, automaticHeight))
                else if (groups != null) host.getString(butter.droid.base.R.string.adaptive_quality,
                    host.getString(butter.droid.base.R.string.adaptive_panel_unknown))
                else StreamRecommendations.automaticLabel(host)
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(15), dp(8), dp(15), dp(8))
            isFocusable = true
            isClickable = true
            background = focusBackground()
            setOnClickListener { playAutomatic() }
        })
        infoButton = if (groups != null) AdaptiveResolutionInfoButton(host).apply {
            background = focusBackground()
        } else null
        infoButton?.let { qualityBar.addView(it, LinearLayout.LayoutParams(dp(48), dp(44))) }
        updateSelection()
    }

    private fun updateInfoButton() {
        val height = selected?.takeUnless { it == ALL }?.let(StreamOptions::resolution)
            ?.removeSuffix("p")?.toIntOrNull()
        val info = infoButton ?: return
        info.bind(height, StreamRecommendations.profile(host, originalLanguage)) {
            val choices = groups.orEmpty().flatMap { it.choices }
            StreamRecommendations.decision(host, choices, { it.torrent }, { it.key }, originalLanguage).reason
        }
        val selectedButton = selected?.let { buttons[it] } ?: return
        val position = qualityBar.indexOfChild(selectedButton)
        if (position >= 0 && qualityBar.indexOfChild(info) != position + 1) {
            qualityBar.removeView(info)
            qualityBar.addView(info, qualityBar.indexOfChild(selectedButton) + 1,
                LinearLayout.LayoutParams(dp(48), dp(44)))
        }
    }

    private fun updateSelection() {
        buttons.forEach { (quality, button) ->
            val expanded = quality == selected
            val label = qualityLabel(host, quality)
            button.isSelected = expanded
            button.text = "$label ${if (expanded) "▴" else "▾"}"
            button.contentDescription = "$label, ${host.getString(
                if (expanded) R.string.tv_stream_expanded else R.string.tv_stream_collapsed
            )}"
        }
        updateInfoButton()
    }

    private fun render() {
        if (!allowed()) return
        val rows = list ?: return
        rows.removeAllViews()
        visibleCount = 0
        choices = emptyList()
        scroll?.scrollTo(0, 0)
        when {
            loading -> addMessage(host.getString(R.string.loading))
            failed -> {
                addMessage(host.getString(R.string.tv_stream_load_failed))
                addRetry()
            }
            else -> {
                val candidates = if (selected == ALL) groups.orEmpty().flatMap { it.choices }
                    else groups.orEmpty().firstOrNull { it.quality == selected }?.choices.orEmpty()
                choices = StreamRecommendations.order(host, candidates, { it.torrent }, { it.key }, originalLanguage)
                if (choices.isEmpty()) addMessage(host.getString(R.string.tv_stream_quality_unavailable))
                else appendPage()
            }
        }
        val desired = if (loading || failed || choices.isEmpty()) dp(72)
            else dp(8) + minOf(choices.size, StreamOptions.PAGE_SIZE) * dp(58)
        activeDropdown?.update(popupWidth, minOf(desired, popupMaxHeight).coerceAtLeast(1))
    }

    private fun appendPage() {
        if (!allowed()) return
        val rows = list ?: return
        if (visibleCount >= choices.size || choices.isEmpty()) return
        val end = minOf(visibleCount + StreamOptions.PAGE_SIZE, choices.size)
        val start = visibleCount
        visibleCount = end
        for (index in start until end) {
            val choice = choices[index]
            val torrent = choice.torrent
            val healthy = StreamOptions.isHealthy(torrent)
            val name = torrent.name?.takeIf(String::isNotBlank)?.substringBefore('\n')
                ?: torrent.file?.takeIf(String::isNotBlank)
                ?: host.getString(R.string.tv_stream_number, index + 1)
            val status = host.getString(if (healthy) R.string.health_good else R.string.health_bad)
            val quality = qualityLabel(host, StreamOptions.resolution(choice.key)
                ?: torrent.quality?.takeIf(String::isNotBlank) ?: selected.orEmpty())
            val metadata = torrent.seeds?.takeIf { it >= 0 }?.let {
                host.getString(R.string.tv_stream_quality_seeds, quality, it)
            } ?: "$quality · ?"
            val row = LinearLayout(host).apply {
                id = R.id.tv_stream_row
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                minimumHeight = dp(58)
                isFocusable = true
                isFocusableInTouchMode = true
                isClickable = true
                background = focusBackground()
                contentDescription = "$name, $status, $metadata"
                setOnClickListener {
                    if (!allowed()) {
                        return@setOnClickListener
                    }
                    if (!StreamRecommendations.isCompatible(host, torrent, choice.key)) {
                        Toast.makeText(host, butter.droid.base.R.string.no_streams_available, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    dismiss()
                    onPlay(choice)
                }
                onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
                    if (hasFocus && index == visibleCount - 1) appendPage()
                }
            }
            row.addView(View(host).apply {
                id = R.id.tv_stream_health
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (healthy) Color.rgb(67, 196, 112) else Color.rgb(235, 82, 82))
                }
            }, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(10) })
            row.addView(TextView(host).apply {
                text = name
                textSize = 15f
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            row.addView(TextView(host).apply {
                id = R.id.tv_stream_metadata
                text = metadata
                textSize = 13f
                setTextColor(Color.LTGRAY)
                gravity = Gravity.END
                maxLines = 1
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            rows.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
    }

    private fun addMessage(message: String) {
        list?.addView(TextView(host).apply {
            text = message
            textSize = 16f
            setTextColor(Color.LTGRAY)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        })
    }

    private fun addRetry() {
        list?.addView(TextView(host).apply {
            id = R.id.tv_stream_retry
            setText(R.string.tv_stream_retry)
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = focusBackground()
            isFocusable = true
            isClickable = true
            setOnClickListener { requestStreams() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun focusBackground(): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), rounded(Color.rgb(64, 81, 169)))
        addState(intArrayOf(android.R.attr.state_selected), rounded(Color.rgb(50, 59, 110)))
        addState(intArrayOf(), rounded(Color.rgb(43, 45, 54)))
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        cornerRadius = dp(6).toFloat()
        setColor(color)
    }

    private fun dp(value: Int) = (value * host.resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val ALL = "__all__"
        val DEFAULT_QUALITIES = listOf("2160p", "1440p", "1080p", "720p", "480p", "Other")

        fun qualityLabel(host: Activity, quality: String): String = when (quality) {
            ALL -> host.getString(butter.droid.base.R.string.adaptive_all_versions)
            "4320p" -> "8K"
            "2160p" -> "4K"
            "1440p" -> "2K"
            "Other" -> host.getString(R.string.tv_stream_other_quality)
            else -> quality
        }
    }
}
