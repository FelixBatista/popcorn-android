// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.providers.media

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import butter.droid.base.R
import org.popcorntime.shared.DiscoveryFilter

object DiscoveryFiltersDialog {
    fun show(context: Context, current: DiscoveryFilter, onApply: (DiscoveryFilter) -> Unit): AlertDialog {
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
        }
        fun field(hint: Int, value: String?, numeric: Boolean = false) = EditText(context).apply {
            setHint(hint)
            setText(value.orEmpty())
            isSingleLine = true
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
            fields.addView(this)
        }
        val genre = field(R.string.plan3_genre, current.genre)
        val year = field(R.string.plan3_year, current.year, true)
        val rating = field(R.string.plan3_certification, current.certification)
        fun text(field: EditText) = field.text.toString().trim().takeIf(String::isNotEmpty)
        return AlertDialog.Builder(context).setTitle(R.string.plan3_search_filters).setView(fields)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onApply(DiscoveryFilter(text(genre), text(year), text(rating)))
            }.setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.plan3_clear_filters) { _, _ -> onApply(DiscoveryFilter()) }
            .show()
    }
}
