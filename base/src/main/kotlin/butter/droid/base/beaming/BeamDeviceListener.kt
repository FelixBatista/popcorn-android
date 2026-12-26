// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.beaming

import com.connectsdk.device.ConnectableDevice
import com.connectsdk.device.ConnectableDeviceListener
import com.connectsdk.service.DeviceService
import com.connectsdk.service.command.ServiceCommandError

/** Optional callbacks for a connected casting device. */
open class BeamDeviceListener : ConnectableDeviceListener {
    override fun onDeviceReady(device: ConnectableDevice) = Unit
    override fun onDeviceDisconnected(device: ConnectableDevice) = Unit
    override fun onPairingRequired(device: ConnectableDevice, service: DeviceService, pairingType: DeviceService.PairingType) = Unit
    override fun onCapabilityUpdated(device: ConnectableDevice, added: List<String>, removed: List<String>) = Unit
    override fun onConnectionFailed(device: ConnectableDevice, error: ServiceCommandError) = Unit
}
