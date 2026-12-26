// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import butter.droid.R
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.utils.PrefUtils
import butter.droid.base.vpn.VPNManager

class VPNInfoDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog = AlertDialog.Builder(requireContext())
        .setTitle(R.string.vpn_not_installed).setMessage(R.string.vpn_info)
        .setPositiveButton(R.string.vpn_download) { _, _ ->
            val packageName = VPNManager.PACKAGE_VPNHT
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))) }
            catch (_: ActivityNotFoundException) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName"))) }
                catch (_: ActivityNotFoundException) { }
            }
        }.setNeutralButton(R.string.vpn_later, null)
        .setNegativeButton(R.string.vpn_hide) { _, _ -> PrefUtils.save(requireContext(), Prefs.SHOW_VPN, false) }
        .create()

    companion object {
        @JvmStatic fun show(manager: FragmentManager) {
            if (!manager.isStateSaved && manager.findFragmentByTag("vpn_info") == null)
                VPNInfoDialogFragment().show(manager, "vpn_info")
        }
    }
}
