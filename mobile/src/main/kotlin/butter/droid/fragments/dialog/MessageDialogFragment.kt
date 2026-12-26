// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.app.DialogFragment
import android.app.FragmentManager
import android.os.Bundle
import butter.droid.R
import butter.droid.base.ButterApplication

@Suppress("DEPRECATION")
class MessageDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = arguments ?: return super.onCreateDialog(savedInstanceState)
        if (!args.containsKey(TITLE) || !args.containsKey(MESSAGE)) return super.onCreateDialog(savedInstanceState)
        val cancelable = args.getBoolean(CANCELABLE, true)
        isCancelable = cancelable
        val builder = AlertDialog.Builder(activity).setTitle(args.getString(TITLE)).setMessage(args.getString(MESSAGE))
        if (cancelable) builder.setNegativeButton(R.string.ok) { dialog, _ -> dialog.dismiss() }
        return builder.create()
    }

    companion object {
        const val TITLE = "title"
        const val MESSAGE = "message"
        const val CANCELABLE = "cancelable"

        @JvmStatic @JvmOverloads fun show(manager: FragmentManager, title: String, message: String, cancelable: Boolean = true) {
            MessageDialogFragment().apply {
                arguments = Bundle().apply {
                    putString(TITLE, title)
                    putString(MESSAGE, message)
                    putBoolean(CANCELABLE, cancelable)
                }
            }.show(manager, "overlay_fragment")
        }

        @JvmStatic @JvmOverloads fun show(manager: FragmentManager, title: Int, message: Int, cancelable: Boolean = true) {
            val context = ButterApplication.getAppContext()
            show(manager, context.getString(title), context.getString(message), cancelable)
        }
    }
}
