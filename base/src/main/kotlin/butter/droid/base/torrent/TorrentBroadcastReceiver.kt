// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.torrent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class TorrentBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == STOP) TorrentService.stop()
    }

    companion object {
        const val STOP = "pct.droid.base.torrent.TorrentBroadcastReceiver.STOP"
        const val REQUEST_CODE = 21412
    }
}
