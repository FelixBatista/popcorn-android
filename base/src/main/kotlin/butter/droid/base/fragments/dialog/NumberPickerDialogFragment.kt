// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.view.ViewGroup
import android.widget.NumberPicker
import androidx.fragment.app.DialogFragment
import butter.droid.base.R

class NumberPickerDialogFragment : DialogFragment() {
    fun interface ResultListener { fun onNewValue(value: Int) }
    private var listener: ResultListener? = null
    fun setOnResultListener(value: ResultListener?) { listener = value }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = arguments
        val callback = listener
        if (args == null || callback == null) return AlertDialog.Builder(requireContext())
            .setNegativeButton(R.string.cancel, null).create()
        val min = args.getInt(MIN_VALUE)
        val max = args.getInt(MAX_VALUE)
        val range = (max.toLong() - min).coerceIn(0, 100000).toInt()
        val picker = NumberPicker(requireContext()).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            wrapSelectorWheel = false
            minValue = 0
            maxValue = range
            setFormatter { (it + min).toString() }
            value = (args.getInt(DEFAULT_VALUE, min).toLong() - min).coerceIn(0, range.toLong()).toInt()
            if (args.containsKey(FOCUSABLE) && !args.getBoolean(FOCUSABLE)) descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        return AlertDialog.Builder(requireContext()).setTitle(args.getString(TITLE)).setView(picker)
            .setPositiveButton(R.string.ok) { _, _ ->
                picker.clearFocus()
                callback.onNewValue(picker.value + min)
            }.setNegativeButton(R.string.cancel, null).create()
    }

    companion object {
        const val TITLE = "title"
        const val MAX_VALUE = "max_val"
        const val MIN_VALUE = "min_val"
        const val DEFAULT_VALUE = "default_val"
        const val FOCUSABLE = "focusable"
    }
}
