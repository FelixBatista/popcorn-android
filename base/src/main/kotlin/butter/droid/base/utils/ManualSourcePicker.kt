// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast
import butter.droid.base.R
import butter.droid.base.torrent.StreamInfo
import org.popcorntime.shared.ManualSourcePolicy

/** Presents the same locally ranked sources on touch and TV interfaces. */
object ManualSourcePicker {
    fun show(
        activity: Activity, info: StreamInfo, duration: Long, position: () -> Long,
        selected: (StreamInfo, Long, Long) -> Unit,
    ) {
        val choices = StreamRecommendations.order(activity, ManualSources.choices(info), { it.torrent }, { it.label })
        if (choices.isEmpty()) {
            Toast.makeText(activity, R.string.player_sources_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = choices.map { choice ->
            val count = choice.torrent.seeds?.takeIf { it >= 0 }?.toString()
                ?: activity.getString(R.string.adaptive_panel_unknown)
            activity.getString(R.string.adaptive_version_seeds, choice.label, count)
        }.toTypedArray()
        AlertDialog.Builder(activity).setTitle(R.string.player_change_source)
            .setItems(labels) { _, index ->
                val choice = choices[index]
                if (!StreamRecommendations.isCompatible(activity, choice.torrent, choice.label)) {
                    Toast.makeText(activity, R.string.no_streams_available, Toast.LENGTH_SHORT).show()
                    return@setItems
                }
                val previousPosition = position().coerceAtLeast(0)
                val decision = ManualSourcePolicy.decide(ManualSources.current(info, duration), choice.option, previousPosition)
                fun switch() {
                    val latestPosition = position().coerceAtLeast(0)
                    selected(info.withSource(choice.torrent.url, choice.torrent.file, choice.label),
                        if (decision.positionMs > 0) latestPosition else 0, latestPosition)
                }
                if (decision.confirmRestart) {
                    AlertDialog.Builder(activity).setTitle(R.string.player_change_source)
                        .setMessage(R.string.player_source_restart_message)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.player_source_restart) { _, _ -> switch() }.show()
                } else switch()
            }.show()
    }
}
