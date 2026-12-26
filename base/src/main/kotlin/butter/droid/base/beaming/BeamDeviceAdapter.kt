// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.beaming

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import butter.droid.base.R
import butter.droid.base.utils.ThreadUtils
import com.connectsdk.device.ConnectableDevice
import com.connectsdk.discovery.DiscoveryManager
import com.connectsdk.discovery.DiscoveryManagerListener
import com.connectsdk.service.*
import com.connectsdk.service.command.ServiceCommandError

/** Displays a stable snapshot of the devices discovered by Connect SDK. */
class BeamDeviceAdapter(context: Context) : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private val manager = BeamManager.getInstance(context)
    private var devices = manager.devices.toSortedMap().values.toList()
    private var destroyed = false

    private val listener = object : DiscoveryManagerListener {
        override fun onDeviceAdded(manager: DiscoveryManager, device: ConnectableDevice) = refresh()
        override fun onDeviceUpdated(manager: DiscoveryManager, device: ConnectableDevice) = refresh()
        override fun onDeviceRemoved(manager: DiscoveryManager, device: ConnectableDevice) = refresh()
        override fun onDiscoveryFailed(manager: DiscoveryManager, error: ServiceCommandError) = Unit
    }

    init { manager.addDiscoveryListener(listener) }

    fun destroy() {
        destroyed = true
        manager.removeDiscoveryListener(listener)
    }

    private fun refresh() = ThreadUtils.runOnUiThread {
        if (!destroyed) {
            devices = manager.devices.toSortedMap().values.toList()
            notifyDataSetChanged()
        }
    }

    override fun getCount() = devices.size
    override fun getItem(position: Int): ConnectableDevice = devices[position]
    override fun getItemId(position: Int) = position.toLong()

    private data class Holder(val icon: ImageView, val name: TextView, val services: TextView)

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.casting_dialog_listitem, parent, false)
        val holder = (view.tag as? Holder) ?: Holder(
            view.findViewById(android.R.id.icon), view.findViewById(android.R.id.text1),
            view.findViewById(android.R.id.text2)
        ).also { view.tag = it }
        val device = getItem(position)
        val types = device.services.mapNotNull { service ->
            when (service) {
                is CastService -> "Google Cast"
                is DLNAService -> "DLNA"
                is AirPlayService -> "AirPlay"
                is RokuService -> "Roku"
                is WebOSTVService -> "webOS TV"
                is NetcastTVService -> "Netcast"
                else -> null
            }
        }.distinct()
        val icon = when {
            "Google Cast" in types -> R.drawable.ic_googlecast
            "AirPlay" in types -> R.drawable.ic_airplay
            else -> R.drawable.ic_dlna
        }
        holder.icon.setImageResource(icon)
        holder.name.text = device.friendlyName
        holder.services.text = types.joinToString(", ").ifEmpty { "Beaming Device" }
        return view
    }
}
