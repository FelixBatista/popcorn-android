/* Copyright (C) 2015-2018 Sébastiaan (github.com/se-bastiaan)
 * Licensed under the Apache License, Version 2.0. See third_party/Apache-2.0.txt.
 */
package com.github.se_bastiaan.torrentstream

import java.io.File

/** Options for the Android torrent session. Java callers use the nested builder. */
class TorrentOptions private constructor() {
    @JvmField var saveLocation: String = "/"
    @JvmField var proxyHost: String? = null
    @JvmField var proxyUsername: String? = null
    @JvmField var proxyPassword: String? = null
    @JvmField var peerFingerprint: String? = null
    @JvmField var maxDownloadSpeed: Int? = 0
    @JvmField var maxUploadSpeed: Int? = 0
    @JvmField var maxConnections: Int? = 200
    @JvmField var maxDht: Int? = 88
    @JvmField var listeningPort: Int? = -1
    @JvmField var listenInterfaces: String? = null
    @JvmField var removeFiles: Boolean? = false
    @JvmField var anonymousMode: Boolean? = false
    @JvmField var autoDownload: Boolean? = true
    @JvmField var prepareSize: Long? = 20 * 1024L * 1024L

    private constructor(other: TorrentOptions) : this() {
        saveLocation = other.saveLocation
        proxyHost = other.proxyHost
        proxyUsername = other.proxyUsername
        proxyPassword = other.proxyPassword
        peerFingerprint = other.peerFingerprint
        maxDownloadSpeed = other.maxDownloadSpeed
        maxUploadSpeed = other.maxUploadSpeed
        maxConnections = other.maxConnections
        maxDht = other.maxDht
        listeningPort = other.listeningPort
        listenInterfaces = other.listenInterfaces
        removeFiles = other.removeFiles
        anonymousMode = other.anonymousMode
        autoDownload = other.autoDownload
        prepareSize = other.prepareSize
    }

    fun toBuilder(): Builder = Builder(this)

    class Builder {
        private val options: TorrentOptions

        constructor() { options = TorrentOptions() }
        internal constructor(other: TorrentOptions) { options = TorrentOptions(other) }

        fun saveLocation(value: String) = apply { options.saveLocation = value }
        fun saveLocation(value: File) = apply { options.saveLocation = value.absolutePath }
        fun maxUploadSpeed(value: Int?) = apply { options.maxUploadSpeed = value }
        fun maxDownloadSpeed(value: Int?) = apply { options.maxDownloadSpeed = value }
        fun maxConnections(value: Int?) = apply { options.maxConnections = value }
        fun maxActiveDHT(value: Int?) = apply { options.maxDht = value }
        fun removeFilesAfterStop(value: Boolean?) = apply { options.removeFiles = value }
        fun prepareSize(value: Long?) = apply { options.prepareSize = value }
        fun listeningPort(value: Int?) = apply { options.listeningPort = value }
        fun listenInterfaces(value: String?) = apply { options.listenInterfaces = value }
        fun proxy(host: String?, username: String?, password: String?) = apply {
            options.proxyHost = host
            options.proxyUsername = username
            options.proxyPassword = password
        }
        fun peerFingerprint(value: String?) = apply {
            options.peerFingerprint = value
            options.anonymousMode = false
        }
        fun anonymousMode(value: Boolean?) = apply {
            options.anonymousMode = value
            if (value == true) options.peerFingerprint = null
        }
        fun autoDownload(value: Boolean?) = apply { options.autoDownload = value }
        fun build(): TorrentOptions = options
    }
}
