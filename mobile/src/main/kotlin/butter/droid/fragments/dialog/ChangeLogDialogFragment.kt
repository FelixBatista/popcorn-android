// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import butter.droid.R

class ChangeLogDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog = AlertDialog.Builder(requireContext())
        .setTitle(R.string.changelog).setMessage(R.string.modernization_changelog)
        .setPositiveButton(R.string.ok, null).create()
}
