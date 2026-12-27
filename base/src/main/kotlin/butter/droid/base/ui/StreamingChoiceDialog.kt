// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import butter.droid.base.R

/** A shared, touch- and D-pad-friendly choice sheet using the streaming palette. */
object StreamingChoiceDialog {
    fun show(
        activity: Activity,
        title: CharSequence,
        choices: List<String>,
        selected: Int,
        onSelected: (Int) -> Unit,
    ): Dialog {
        require(choices.isNotEmpty())
        fun dp(value: Int) = (value * activity.resources.displayMetrics.density + .5f).toInt()
        fun label(text: CharSequence, size: Float, color: Int) = TextView(activity).apply {
            this.text = text
            textSize = size
            setTextColor(ContextCompat.getColor(activity, color))
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }
        fun action(text: CharSequence, primary: Boolean, click: () -> Unit) =
            label(text, 17f, if (primary) R.color.streaming_primary_text else R.color.streaming_text).apply {
                minHeight = dp(48)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = ContextCompat.getDrawable(activity,
                    if (primary) R.drawable.streaming_primary else R.drawable.streaming_focus)
                isFocusable = true
                isClickable = true
                setOnClickListener { click() }
            }

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(activity, R.drawable.streaming_panel)
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        panel.addView(label(title, 23f, R.color.streaming_text).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(-1, -2))
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = true
            isFocusable = false
        }
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        var initial: View? = null
        choices.forEachIndexed { index, choice ->
            val checked = index == selected
            val row = action(choice, checked) {
                dialog.dismiss()
                onSelected(index)
            }.apply {
                isSelected = checked
                contentDescription = choice
            }
            if (checked || (initial == null && selected !in choices.indices)) initial = row
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        }
        scroll.addView(list)
        val maxHeight = (activity.resources.displayMetrics.heightPixels * .55f).toInt()
        val listHeight = minOf(dp(53) * choices.size, maxHeight).coerceAtLeast(dp(48))
        panel.addView(scroll, LinearLayout.LayoutParams(-1, listHeight).apply { topMargin = dp(10) })
        val cancel = action(activity.getString(android.R.string.cancel), false) { dialog.dismiss() }
        panel.addView(cancel, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.END
            topMargin = dp(12)
        })
        dialog.setContentView(panel)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(.65f)
        }
        dialog.show()
        val width = minOf(dp(520), activity.resources.displayMetrics.widthPixels - dp(48)).coerceAtLeast(dp(200))
        dialog.window?.setLayout(width, -2)
        initial?.let { row ->
            scroll.post {
                row.requestFocus()
                scroll.scrollTo(0, (row.top - dp(5)).coerceAtLeast(0))
            }
        }
        return dialog
    }
}
