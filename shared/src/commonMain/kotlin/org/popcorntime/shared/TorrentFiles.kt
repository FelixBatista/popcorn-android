package org.popcorntime.shared

/** File selection and piece boundaries shared by the Android and desktop engines. */
object TorrentFiles {
    private val videoExtensions = setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "ts", "mpeg", "mpg")

    @JvmStatic
    fun select(names: Array<String>, sizes: LongArray, requested: Int?, videosOnly: Boolean): Int {
        require(names.size == sizes.size)
        fun isVideo(index: Int) = names[index].substringAfterLast('.', "").lowercase() in videoExtensions
        if (requested != null && requested in names.indices && sizes[requested] > 0 &&
            (!videosOnly || isVideo(requested))) return requested
        val videos = names.indices.filter { sizes[it] > 0 && isVideo(it) }
        val candidates = if (videos.isNotEmpty() || videosOnly) videos else names.indices.filter { sizes[it] > 0 }
        return candidates.maxByOrNull { sizes[it] } ?: -1
    }

    /** Exclusive file-relative end of the piece containing offset. */
    @JvmStatic
    fun pieceEnd(fileOffset: Long, fileSize: Long, pieceLength: Int, offset: Long): Long {
        require(fileOffset >= 0 && fileSize >= 0 && pieceLength > 0 && offset in 0..fileSize)
        if (offset == fileSize) return fileSize
        val remaining = pieceLength - (fileOffset + offset) % pieceLength
        return offset + minOf(fileSize - offset, remaining)
    }
}
