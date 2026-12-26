package com.github.se_bastiaan.torrentstreamserver

import com.github.se_bastiaan.torrentstream.listeners.TorrentListener

interface TorrentServerListener : TorrentListener {
    fun onServerReady(url: String)
}
