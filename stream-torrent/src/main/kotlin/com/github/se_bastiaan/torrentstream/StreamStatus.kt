/* Copyright (C) 2015-2018 Sébastiaan (github.com/se-bastiaan)
 * Licensed under the Apache License, Version 2.0. See third_party/Apache-2.0.txt.
 */
package com.github.se_bastiaan.torrentstream

/** Progress values exposed to Android playback and download screens. */
class StreamStatus(
    @JvmField val progress: Float,
    @JvmField val bufferProgress: Int,
    @JvmField val seeds: Int,
    @JvmField val downloadSpeed: Int,
    @JvmField val contiguousBytes: Long,
    @JvmField val fileSize: Long,
    @JvmField val verifiedBytes: Long = 0,
    @JvmField val readableBytes: Long = 0,
    @JvmField val storageSuspended: Boolean = false,
    @JvmField val availableStorageBytes: Long = 0,
)
