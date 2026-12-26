// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.fragments.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import butter.droid.R
import butter.droid.base.beaming.BeamDeviceAdapter
import butter.droid.base.beaming.BeamManager

class BeamDeviceSelectorDialogFragment : DialogFragment() {
    private var adapter: BeamDeviceAdapter? = null
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val manager = BeamManager.getInstance(requireContext())
        val builder = AlertDialog.Builder(requireContext())
        val device = manager.connectedDevice
        if (manager.isConnected && device != null) {
            builder.setTitle(getString(R.string.connected_to) + " " + device.friendlyName)
                .setNeutralButton(R.string.disconnect) { _, _ -> manager.disconnect() }
        } else {
            val devices = BeamDeviceAdapter(requireContext())
            adapter = devices
            builder.setTitle(R.string.select_beaming).setNegativeButton(R.string.cancel, null)
                .setSingleChoiceItems(devices, -1) { dialog, position ->
                    if (position in 0 until devices.count) manager.connect(devices.getItem(position))
                    dialog.dismiss()
                }
        }
        return builder.create()
    }
    override fun onDestroyView() {
        adapter?.destroy()
        adapter = null
        super.onDestroyView()
    }
    companion object {
        @JvmStatic fun show(manager: FragmentManager) {
            if (!manager.isStateSaved && manager.findFragmentByTag("beam_devices") == null)
                BeamDeviceSelectorDialogFragment().show(manager, "beam_devices")
        }
    }
}
