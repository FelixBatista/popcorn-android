package com.github.se_bastiaan.torrentstreamserver

class TorrentStreamNotInitializedException :
    Exception("TorrentStream has not been initialized yet. Please start TorrentStream before starting a stream.")
