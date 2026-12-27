// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.ui

import android.app.Activity
import android.app.Dialog
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import butter.droid.base.providers.media.StreamOptions
import butter.droid.base.providers.media.models.Media
import butter.droid.base.ui.StreamingChoiceDialog
import butter.droid.base.utils.StreamRecommendations
import butter.droid.tv.R
import okhttp3.Call
import org.popcorntime.shared.StreamingResolution

typealias TVStreamRequest = ((Map<String, Media.Torrent>) -> Unit, () -> Unit) -> Call?

/** Loads metadata ahead of playback; the primary action starts the recommended version. */
internal class TVWatchControls(
    private val host: Activity,
    private val title: String,
    private val canPlay: () -> Boolean,
    private val requestStreams: TVStreamRequest,
    private val onPlay: (StreamOptions.Choice) -> Unit,
) {
    private val ui = TVStreamingViews(host)
    val view = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private var streams: Map<String, Media.Torrent>? = null
    private var request: Call? = null
    private var dialog: Dialog? = null
    private var picker: TVStreamPicker? = null
    private var closed = false
    private var selectedResolution: String? = null
    private var pendingPlay = false
    private val watch = ui.action(host.getString(R.string.streaming_watch), true) { watch() }
    private val resolution = ui.action(host.getString(R.string.streaming_resolution)) { chooseResolution() }
    private val versions = ui.action(host.getString(R.string.streaming_versions)) { chooseVersion() }
    private val message = ui.label("", 14f, R.color.streaming_muted)
    private val retry = ui.action(host.getString(R.string.streaming_retry)) { load() }
    private val actions = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }

    init {
        ui.addRowChild(actions, watch)
        ui.addRowChild(actions, resolution)
        ui.addColumnChild(view, actions)
        ui.addColumnChild(view, message, 8)
        ui.addColumnChild(view, retry, 8)
        ui.addColumnChild(view, versions, 8)
        load()
    }

    private fun allowed() = !closed && !host.isFinishing && !host.isDestroyed && canPlay()

    private fun load() {
        if (!allowed()) return
        request?.cancel()
        streams = null
        selectedResolution = null
        pendingPlay = false
        watch.isEnabled = false
        resolution.visibility = View.GONE
        versions.visibility = View.GONE
        retry.visibility = View.GONE
        message.visibility = View.VISIBLE
        message.text = host.getString(R.string.loading)
        val call = try {
            requestStreams({ result ->
                if (allowed()) {
                    request = null
                    if (result.isEmpty()) fail() else loaded(result)
                }
            }, {
                if (allowed()) { request = null; fail() }
            })
        } catch (_: Exception) {
            fail()
            null
        }
        // Providers may complete synchronously.
        if (streams == null && retry.visibility != View.VISIBLE && allowed()) request = call
        else if (!allowed()) call?.cancel()
    }

    private fun loaded(result: Map<String, Media.Torrent>) {
        streams = result
        watch.isEnabled = true
        message.visibility = View.GONE
        val groups = StreamOptions.groups(result)
        val known = groups.any { StreamingResolution.height(it.quality) != null }
        resolution.visibility = if (known) View.VISIBLE else View.GONE
        versions.visibility = if (result.size > 1) View.VISIBLE else View.GONE
        updateResolution()
        if (pendingPlay) { pendingPlay = false; watch() }
        else if (view.isShown && view.rootView.findFocus() == null) watch.requestFocus()
    }

    private fun fail() {
        if (!allowed()) return
        watch.isEnabled = false
        message.text = host.getString(R.string.streaming_load_failed)
        message.visibility = View.VISIBLE
        retry.visibility = View.VISIBLE
        pendingPlay = false
    }

    private fun watch() {
        if (!allowed()) return
        val available = streams
        if (available == null) { pendingPlay = true; return }
        val choices = StreamOptions.groups(available)
            .filter { selectedResolution == null || it.quality == selectedResolution }
            .flatMap { it.choices }
        val best = StreamRecommendations.recommended(host, choices, { it.torrent }, { it.key })
        if (best != null && allowed()) onPlay(best)
        else Toast.makeText(host, R.string.streaming_load_failed, Toast.LENGTH_SHORT).show()
    }

    private fun chooseResolution() {
        val available = streams ?: return
        if (!allowed()) return
        val qualities = StreamOptions.groups(available).map { it.quality }
            .filter { StreamingResolution.height(it) != null }
        if (qualities.isEmpty()) return
        val labels = listOf(host.getString(R.string.streaming_automatic)) +
            qualities.map { StreamingResolution.fromLabel(it) ?: it }
        val checked = selectedResolution?.let { qualities.indexOf(it) + 1 } ?: 0
        dialog?.dismiss()
        dialog = StreamingChoiceDialog.show(host, host.getString(R.string.streaming_resolution), labels, checked) { index ->
                selectedResolution = qualities.getOrNull(index - 1)
                updateResolution()
        }
    }

    private fun updateResolution() {
        val label = selectedResolution?.let { StreamingResolution.fromLabel(it) ?: it }
            ?: host.getString(R.string.streaming_automatic)
        resolution.text = host.getString(R.string.streaming_resolution) + " · " + label
    }

    private fun chooseVersion() {
        val available = streams ?: return
        if (!allowed()) return
        picker?.dismiss()
        picker = TVStreamPicker(host, title, available, onRequest = { null }, canPlay = ::allowed,
            onPlay = { if (allowed()) onPlay(it) }).also { it.showAll() }
    }

    fun dispose() {
        closed = true
        request?.cancel()
        request = null
        dialog?.dismiss()
        dialog = null
        picker?.dismiss()
        picker = null
    }
}
