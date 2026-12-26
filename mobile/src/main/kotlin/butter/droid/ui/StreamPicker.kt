// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.ui

import android.content.Context
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import butter.droid.R
import butter.droid.base.utils.StreamRecommendations
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.PrefUtils
import java.util.Locale

/** Shared movie and episode stream filters and actions. All methods run on the UI thread. */
class StreamPicker(
    root: View,
    private val onSelection: (Choice?) -> Unit,
    private val onPlay: (Choice) -> Unit,
    private val onDownload: (Choice) -> Unit,
) {
    data class Choice(val key: String, val torrent: Media.Torrent)

    private val context = root.context
    private val quality = root.findViewById<Spinner>(R.id.stream_quality_filter)
    private val size = root.findViewById<SeekBar>(R.id.stream_size_filter)
    private val sizeLabel = root.findViewById<TextView>(R.id.stream_size_label)
    private val list = root.findViewById<LinearLayout>(R.id.stream_list)
    private val play = root.findViewById<ImageButton>(R.id.play_button)
    private var choices: List<Choice> = emptyList()
    private var selected: Choice? = null
    private var lastQuality = 0

    init {
        size.progress = PrefUtils.get(context, Prefs.STREAM_MAX_SIZE_GB, 0).coerceIn(0, size.max)
        size.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                updateSizeLabel()
                if (!fromUser) render()
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) {
                PrefUtils.save(context, Prefs.STREAM_MAX_SIZE_GB, bar.progress)
                render()
            }
        })
        updateSizeLabel()
    }

    fun setLoading(loading: Boolean) {
        quality.isEnabled = !loading
        size.isEnabled = !loading
        if (loading) {
            play.isEnabled = false
            list.removeAllViews()
            list.addView(message(R.string.loading))
        }
    }

    fun setChoices(values: Map<String, Media.Torrent>?) {
        choices = values.orEmpty().map { Choice(it.key, it.value) }
        val all = context.getString(R.string.stream_quality_all)
        val qualities = (listOf(all) + choices.map { it.torrent.quality?.takeIf(String::isNotEmpty) ?: it.key }).distinct()
        val adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, qualities)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        quality.onItemSelectedListener = null
        quality.adapter = adapter
        val preferred = PrefUtils.get(context, Prefs.STREAM_QUALITY_FILTER, "")
        lastQuality = qualities.indexOf(preferred).coerceAtLeast(0)
        quality.setSelection(lastQuality, false)
        quality.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position != lastQuality && position in qualities.indices) {
                    lastQuality = position
                    PrefUtils.save(context, Prefs.STREAM_QUALITY_FILTER, qualities[position].takeUnless { it == all }.orEmpty())
                }
                render()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) { render() }
        }
        setLoading(false)
        render()
    }

    fun current(): Choice? = selected

    private fun render() {
        val filter = quality.selectedItem as? String
        val all = context.getString(R.string.stream_quality_all)
        val maxBytes = if (size.progress == 0) Long.MAX_VALUE else size.progress * 1024L * 1024 * 1024
        val matching = choices.filter {
            val label = it.torrent.quality?.takeIf(String::isNotEmpty) ?: it.key
            (filter == null || filter == all || filter == label) &&
                (it.torrent.sizeBytes == 0L || it.torrent.sizeBytes <= maxBytes)
        }.sortedWith(compareByDescending<Choice> { it.torrent.seeds ?: 0 }.thenByDescending { it.torrent.sizeBytes })
        val label: (Choice) -> String = { it.torrent.quality?.takeIf(String::isNotEmpty) ?: it.key }
        val visible = StreamRecommendations.order(context, matching, { it.torrent }, label)
        val recommendation = StreamRecommendations.recommended(context, matching, { it.torrent }, label)
        if (selected !in visible) selected = recommendation
        play.isEnabled = selected != null
        play.alpha = if (selected == null) 0.45f else 1f
        onSelection(selected)
        list.removeAllViews()
        if (visible.isEmpty()) {
            list.addView(message(if (choices.isEmpty()) R.string.no_streams_available else R.string.stream_no_matches))
            return
        }
        visible.forEach { choice ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(4), dp(10))
                val attr = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)) {
                    setBackgroundResource(attr.resourceId)
                }
                setOnClickListener { select(choice); onPlay(choice) }
            }
            val details = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val torrent = choice.torrent
            details.addView(TextView(context).apply {
                text = torrent.name?.takeIf(String::isNotEmpty) ?: torrent.file.orEmpty()
                setTextColor(color(R.color.text_color))
                textSize = 14f
                maxLines = 3
            })
            details.addView(TextView(context).apply {
                text = if (choice == recommendation) context.getString(R.string.plan3_recommended) + " · " + metadata(torrent)
                    else metadata(torrent)
                setTextColor(color(R.color.secondary_text_color))
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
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
    }

    private fun select(choice: Choice) { selected = choice; onSelection(choice) }

    private fun updateSizeLabel() {
        sizeLabel.text = if (size.progress == 0) context.getString(R.string.stream_size_any)
            else context.getString(R.string.stream_size_gb, size.progress)
    }

    private fun message(resource: Int) = TextView(context).apply {
        setText(resource)
        setTextColor(color(R.color.secondary_text_color))
        setPadding(0, dp(16), 0, dp(16))
    }

    private fun metadata(torrent: Media.Torrent): String {
        val bytes = torrent.sizeBytes
        val sizeText = when {
            bytes <= 0 -> "size unknown"
            bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
            else -> String.format(Locale.US, "%.0f MB", bytes / (1024.0 * 1024))
        }
        return listOf(torrent.quality?.takeIf(String::isNotEmpty) ?: "stream", "${torrent.seeds ?: 0} seeds",
            sizeText, torrent.source?.takeIf(String::isNotEmpty) ?: "Torrentio").joinToString(" • ")
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
    private fun color(resource: Int) = ContextCompat.getColor(context, resource)
}
