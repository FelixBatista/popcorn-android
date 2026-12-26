// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import butter.droid.R

class SynopsisDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val content = layoutInflater.inflate(R.layout.fragment_synopsis, null)
        content.findViewById<TextView>(R.id.synopsis).text = arguments?.getString("text").orEmpty()
        return AlertDialog.Builder(requireContext()).setView(content)
            .setNeutralButton(R.string.close) { dialog, _ -> dialog.dismiss() }.create()
    }
}
