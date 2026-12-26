// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import butter.droid.base.ButterApplication
import butter.droid.base.R

/** A list or single-choice dialog. The caller owns the selection callback. */
class StringArraySelectorDialogFragment : DialogFragment() {
    private var listener: DialogInterface.OnClickListener? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = arguments
        val builder = AlertDialog.Builder(requireContext())
        val callback = listener
        val items = args?.getStringArray(ARRAY)
        if (args == null || items == null || callback == null) {
            return builder.setMessage(R.string.unknown_error).setNegativeButton(R.string.cancel, null).create()
        }
        builder.setTitle(args.getString(TITLE)).setNegativeButton(R.string.cancel, null)
        if (args.getBoolean(SINGLE)) builder.setSingleChoiceItems(items, args.getInt(POSITION, -1), callback)
        else builder.setItems(items, callback)
        return builder.create()
    }

    override fun onDestroy() {
        listener = null
        super.onDestroy()
    }

    companion object {
        private const val ARRAY = "array"
        private const val TITLE = "title"
        private const val SINGLE = "single"
        private const val POSITION = "position"

        private fun open(manager: FragmentManager, title: String, items: Array<String>, position: Int,
                         single: Boolean, callback: DialogInterface.OnClickListener) {
            StringArraySelectorDialogFragment().apply {
                arguments = Bundle().apply {
                    putString(TITLE, title)
                    putStringArray(ARRAY, items)
                    putBoolean(SINGLE, single)
                    putInt(POSITION, position)
                }
                listener = callback
            }.show(manager, "overlay_fragment")
        }

        @JvmStatic fun show(manager: FragmentManager, title: String, items: Array<String>, position: Int,
                            callback: DialogInterface.OnClickListener) = open(manager, title, items, position, false, callback)
        @JvmStatic fun show(manager: FragmentManager, title: Int, items: Array<String>, position: Int,
                            callback: DialogInterface.OnClickListener) =
            show(manager, ButterApplication.getAppContext().getString(title), items, position, callback)
        @JvmStatic fun show(manager: FragmentManager, title: Int, items: List<String>, position: Int,
                            callback: DialogInterface.OnClickListener) = show(manager, title, items.toTypedArray(), position, callback)
        @JvmStatic fun showSingleChoice(manager: FragmentManager, title: String, items: Array<String>, position: Int,
                                        callback: DialogInterface.OnClickListener) = open(manager, title, items, position, true, callback)
        @JvmStatic fun showSingleChoice(manager: FragmentManager, title: Int, items: Array<String>, position: Int,
                                        callback: DialogInterface.OnClickListener) =
            showSingleChoice(manager, ButterApplication.getAppContext().getString(title), items, position, callback)
        @JvmStatic fun showSingleChoice(manager: FragmentManager, title: Int, items: List<String>, position: Int,
                                        callback: DialogInterface.OnClickListener) = showSingleChoice(manager, title, items.toTypedArray(), position, callback)
    }
}
