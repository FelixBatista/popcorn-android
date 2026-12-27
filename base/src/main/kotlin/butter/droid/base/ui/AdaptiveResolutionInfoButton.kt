// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.ui

import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.widget.TextView
import butter.droid.base.R
import butter.droid.base.utils.StreamRecommendations
import org.popcorntime.shared.AdaptivePlayback
import org.popcorntime.shared.AdaptiveProfile

/** Opens resolution details, with a warning only for a known manual limit. */
class AdaptiveResolutionInfoButton(context: Context) : TextView(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    init {
        gravity = Gravity.CENTER
        minWidth = dp(48)
        minHeight = dp(44)
        textSize = 20f
        isFocusable = true
        isClickable = true
    }

    fun bind(height: Int?, profile: AdaptiveProfile, explanation: () -> String) {
        // The provisional 720p network ceiling does not establish a warning.
        val knownCeiling = AdaptivePlayback.warningCeiling(profile)
        val warning = height != null && height > 0 && height > knownCeiling
        text = if (warning) "⚠︎" else "ⓘ"
        setTextColor(if (warning) 0xffffc857.toInt() else 0xffbac8ff.toInt())
        contentDescription = context.getString(
            if (warning) R.string.adaptive_warning_info else R.string.adaptive_panel_info,
        )
        setOnClickListener {
            val message = if (warning) {
                val chosen = StreamRecommendations.resolutionLabel(height)
                if (knownCeiling > 0) context.getString(
                    R.string.adaptive_warning_message, chosen, StreamRecommendations.resolutionLabel(knownCeiling),
                ) else context.getString(R.string.adaptive_warning_no_limit, chosen)
            } else explanation()
            AlertDialog.Builder(context)
                .setTitle(if (warning) R.string.adaptive_warning_info else R.string.adaptive_panel_info)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }
}
