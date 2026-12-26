// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import butter.droid.base.content.preferences.DefaultQuality
import butter.droid.base.providers.media.StreamOptions
import butter.droid.base.providers.media.models.Media
import butter.droid.tv.R
import okhttp3.Call

/** A remote-friendly quality selector. Streams are requested only after a quality is opened. */
class TVStreamPicker(
    private val host: Activity,
    private val title: CharSequence,
    initialStreams: Map<String, Media.Torrent>? = null,
    private val onRequest: (TVStreamPicker) -> Call?,
    private val onPlay: (StreamOptions.Choice) -> Unit,
) {
    private var groups = initialStreams?.takeIf { it.isNotEmpty() }?.let(StreamOptions::groups)
    private var selected: String? = null
    private var loading = false
    private var failed = false
    private var request: Call? = null
    private var visibleCount = 0
    private var choices: List<StreamOptions.Choice> = emptyList()
    private var dialog: AlertDialog? = null
    private val buttons = linkedMapOf<String, TextView>()
    private val qualityBar = LinearLayout(host).apply {
        id = R.id.tv_stream_quality_buttons
        orientation = LinearLayout.HORIZONTAL
    }
    private val list = LinearLayout(host).apply {
        id = R.id.tv_stream_rows
        orientation = LinearLayout.VERTICAL
    }
    private val scroll = ScrollView(host).apply {
        isFillViewport = false
        isVerticalScrollBarEnabled = true
        addView(list)
    }

    fun show(initialQuality: String? = null): AlertDialog? {
        if (dialog != null || host.isFinishing || host.isDestroyed) return null
        val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(8))
            addView(HorizontalScrollView(host).apply {
                isHorizontalScrollBarEnabled = false
                addView(qualityBar)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val height = minOf(dp(350), (host.resources.displayMetrics.heightPixels * 0.5).toInt())
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        }
        updateQualityButtons()
        scroll.viewTreeObserver.addOnScrollChangedListener {
            if (scroll.scrollY > 0 && scroll.canScrollVertically(1).not()) appendPage()
        }
        val current = AlertDialog.Builder(host)
            .setTitle(title)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog = current
        current.setOnDismissListener {
            if (dialog === current) {
                cancelRequest()
                dialog = null
            }
        }
        current.show()
        val width = minOf((host.resources.displayMetrics.widthPixels * 0.9).toInt(), dp(900))
        current.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (initialQuality != null) {
            selectQuality(initialQuality)
            buttons[initialQuality]?.requestFocus()
        } else {
            buttons.values.firstOrNull()?.requestFocus()
        }
        return current
    }

    /** Called on the main thread after a request succeeds. */
    fun setStreams(streams: Map<String, Media.Torrent>) {
        if (dialog?.isShowing != true) return
        if (streams.isEmpty()) {
            setError()
            return
        }
        groups = StreamOptions.groups(streams)
        request = null
        loading = false
        failed = false
        val focusedQuality = buttons.entries.firstOrNull { it.value.hasFocus() }?.key
        updateQualityButtons()
        focusedQuality?.let { buttons[it]?.requestFocus() }
        render()
    }

    /** Called on the main thread after a request fails. */
    fun setError() {
        if (dialog?.isShowing != true) return
        request = null
        loading = false
        failed = true
        render()
    }

    fun dismiss() {
        cancelRequest()
        dialog?.dismiss()
        dialog = null
    }

    private fun cancelRequest() {
        request?.cancel()
        request = null
        loading = false
    }

    private fun selectQuality(quality: String) {
        if (loading) {
            selected = quality
            updateSelection()
            return
        }
        if (selected == quality && !failed) {
            selected = null
            updateSelection()
            render()
            return
        }
        selected = quality
        updateSelection()
        if (groups == null) {
            requestStreams()
        } else {
            render()
        }
    }

    private fun requestStreams() {
        if (loading || dialog?.isShowing != true) return
        loading = true
        failed = false
        render()
        val call = try {
            onRequest(this)
        } catch (_: Exception) {
            setError()
            null
        }
        // Cached results and validation failures can invoke the callback synchronously.
        if (loading && dialog?.isShowing == true) request = call
        else if (dialog?.isShowing != true) call?.cancel()
    }

    private fun updateQualityButtons() {
        val availableQualities = groups?.let { available ->
            (available.map { it.quality } + listOfNotNull(selected)).distinct()
        } ?: DEFAULT_QUALITIES
        val qualities = DefaultQuality.prioritize(host, availableQualities) { it }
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
                setOnClickListener { selectQuality(quality) }
                isSelected = quality == selected
            }
            buttons[quality] = button
            qualityBar.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) })
        }
        updateSelection()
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
    }

    private fun render() {
        list.removeAllViews()
        visibleCount = 0
        choices = emptyList()
        scroll.scrollTo(0, 0)
        when {
            selected == null -> return
            loading -> addMessage(host.getString(R.string.loading))
            failed -> {
                addMessage(host.getString(R.string.tv_stream_load_failed))
                addRetry()
            }
            else -> {
                choices = groups.orEmpty().firstOrNull { it.quality == selected }?.choices.orEmpty()
                if (choices.isEmpty()) addMessage(host.getString(R.string.tv_stream_quality_unavailable))
                else appendPage()
            }
        }
    }

    private fun appendPage() {
        if (visibleCount >= choices.size || choices.isEmpty()) return
        val end = minOf(visibleCount + StreamOptions.PAGE_SIZE, choices.size)
        val start = visibleCount
        visibleCount = end
        for (index in start until end) {
            val choice = choices[index]
            val torrent = choice.torrent
            val healthy = StreamOptions.isHealthy(torrent)
            val name = torrent.name?.takeIf(String::isNotBlank)
                ?: torrent.file?.takeIf(String::isNotBlank)
                ?: host.getString(R.string.tv_stream_number, index + 1)
            val status = host.getString(if (healthy) R.string.health_good else R.string.health_bad)
            val metadata = host.getString(R.string.tv_stream_counts, torrent.seeds ?: 0, torrent.peers ?: 0)
            val row = LinearLayout(host).apply {
                id = R.id.tv_stream_row
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(7), dp(12), dp(7))
                minimumHeight = dp(58)
                isFocusable = true
                isFocusableInTouchMode = true
                isClickable = true
                background = focusBackground()
                contentDescription = "$name, $status, $metadata"
                setOnClickListener {
                    dismiss()
                    onPlay(choice)
                }
                // On a TV, moving focus to the last row loads the next page.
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
            }, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(12) })
            row.addView(LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(host).apply {
                    text = name
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(TextView(host).apply {
                    text = metadata
                    textSize = 12f
                    setTextColor(Color.LTGRAY)
                })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            list.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) })
        }
    }

    private fun addMessage(message: String) {
        list.addView(TextView(host).apply {
            text = message
            textSize = 16f
            setTextColor(Color.LTGRAY)
            setPadding(dp(12), dp(20), dp(12), dp(20))
        })
    }

    private fun addRetry() {
        list.addView(TextView(host).apply {
            id = R.id.tv_stream_retry
            setText(R.string.tv_stream_retry)
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(12), dp(12), dp(12))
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
        val DEFAULT_QUALITIES = listOf("2160p", "1440p", "1080p", "720p", "480p", "Other")

        fun qualityLabel(host: Activity, quality: String): String = when (quality) {
            "4320p" -> "8K"
            "2160p" -> "4K"
            "1440p" -> "2K"
            "Other" -> host.getString(R.string.tv_stream_other_quality)
            else -> quality
        }
    }
}
