// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager

/** A two-choice dialog whose optional listener belongs to the current host. */
class OptionDialogFragment : DialogFragment() {
    private var listener: Listener? = null

    interface Listener {
        fun onSelectionPositive()
        fun onSelectionNegative()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = requireArguments()
        return AlertDialog.Builder(requireContext())
            .setTitle(args.getString(TITLE)).setMessage(args.getString(MESSAGE))
            .setPositiveButton(args.getString(POS_BUT)) { _, _ -> listener?.onSelectionPositive() }
            .setNegativeButton(args.getString(NEG_BUT)) { _, _ -> listener?.onSelectionNegative() }
            .create()
    }

    override fun onDestroy() {
        listener = null
        super.onDestroy()
    }

    companion object {
        const val TITLE = "title"
        const val MESSAGE = "message"
        const val POS_BUT = "pos_but"
        const val NEG_BUT = "neg_but"

        @JvmStatic fun show(manager: FragmentManager, title: String, message: String, positive: String, negative: String, listener: Listener?) {
            if (manager.isStateSaved || manager.findFragmentByTag("overlay_fragment") != null) return
            OptionDialogFragment().apply {
                this.listener = listener
                arguments = Bundle().apply {
                    putString(TITLE, title)
                    putString(MESSAGE, message)
                    putString(POS_BUT, positive)
                    putString(NEG_BUT, negative)
                }
            }.show(manager, "overlay_fragment")
        }

        @JvmStatic fun show(context: Context, manager: FragmentManager, title: Int, message: Int, positive: Int, negative: Int, listener: Listener?) =
            show(manager, context.getString(title), context.getString(message), context.getString(positive), context.getString(negative), listener)
    }
}
