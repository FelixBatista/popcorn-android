// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import butter.droid.R

class SeekBarDialogFragment : DialogFragment() {
    fun interface ResultListener { fun onNewValue(value: Int) }
    private var listener: ResultListener? = null
    fun setOnResultListener(value: ResultListener?) { listener = value }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = arguments
        val callback = listener
        if (args == null || callback == null) return AlertDialog.Builder(requireContext())
            .setNegativeButton(R.string.cancel, null).create()
        val min = args.getInt(MIN_VALUE)
        val max = args.getInt(MAX_VALUE).coerceAtLeast(min)
        val label = TextView(requireContext()).apply { gravity = Gravity.CENTER }
        val seek = SeekBar(requireContext()).apply {
            this.max = max - min
            progress = (args.getInt(DEFAULT_VALUE, min) - min).coerceIn(0, this.max)
        }
        fun update() { label.text = "${seek.progress + min} Kb/s" }
        update()
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) = update()
            override fun onStartTrackingTouch(bar: SeekBar?) = Unit
            override fun onStopTrackingTouch(bar: SeekBar?) = Unit
        })
        val layout = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(seek)
            addView(label)
        }
        return AlertDialog.Builder(requireContext()).setTitle(args.getString(TITLE)).setView(layout)
            .setPositiveButton(R.string.ok) { _, _ -> callback.onNewValue(seek.progress + min) }
            .setNegativeButton(R.string.cancel, null).create()
    }

    companion object {
        const val TITLE = "title"
        const val MAX_VALUE = "max_val"
        const val MIN_VALUE = "min_val"
        const val DEFAULT_VALUE = "default_val"
    }
}
