// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.activities

import butter.droid.base.torrent.TorrentService

interface TorrentActivity {
    fun getTorrentService(): TorrentService?
    fun onTorrentServiceConnected()
    fun onTorrentServiceDisconnected()
}
