// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import butter.droid.R
import com.larswerkman.holocolorpicker.ColorPicker
import com.larswerkman.holocolorpicker.OpacityBar
import com.larswerkman.holocolorpicker.SVBar

class ColorPickerDialogFragment : DialogFragment() {
    fun interface ResultListener { fun onNewValue(value: Int) }
    private var listener: ResultListener? = null
    fun setOnResultListener(value: ResultListener?) { listener = value }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = arguments
        val callback = listener
        if (args == null || callback == null) return AlertDialog.Builder(requireContext())
            .setNegativeButton(R.string.cancel, null).create()
        val view = View.inflate(requireContext(), R.layout.fragment_dialog_colorpicker, null)
        val picker = view.findViewById<ColorPicker>(R.id.picker)
        picker.addSVBar(view.findViewById<SVBar>(R.id.svbar))
        picker.addOpacityBar(view.findViewById<OpacityBar>(R.id.opacitybar))
        if (args.containsKey(DEFAULT_VALUE)) {
            val color = args.getInt(DEFAULT_VALUE)
            picker.color = color
            picker.oldCenterColor = color
            picker.setNewCenterColor(color)
        }
        return AlertDialog.Builder(requireContext()).setTitle(args.getString(TITLE)).setView(view)
            .setPositiveButton(R.string.ok) { _, _ -> callback.onNewValue(picker.color) }
            .setNegativeButton(R.string.cancel, null).create()
    }

    companion object {
        const val TITLE = "title"
        const val DEFAULT_VALUE = "default_val"
    }
}
