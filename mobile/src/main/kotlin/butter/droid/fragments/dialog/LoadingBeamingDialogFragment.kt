// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.fragments.dialog

import android.content.DialogInterface
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import butter.droid.R

class LoadingBeamingDialogFragment : DialogFragment() {
    private var cancelListener: DialogInterface.OnCancelListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, R.style.Theme_Dialog_Transparent)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        LayoutInflater.from(ContextThemeWrapper(requireActivity(), R.style.Theme_Butter))
            .inflate(R.layout.fragment_loading_detail, container, false).apply {
                findViewById<TextView>(R.id.progress_textview).setText(R.string.starting_beam)
            }

    override fun onCancel(dialog: DialogInterface) {
        cancelListener?.onCancel(dialog)
        super.onCancel(dialog)
    }

    fun setOnCancelListener(listener: DialogInterface.OnCancelListener?) { cancelListener = listener }
    override fun onDestroy() { cancelListener = null; super.onDestroy() }

    companion object {
        @JvmStatic fun newInstance() = LoadingBeamingDialogFragment()
    }
}
