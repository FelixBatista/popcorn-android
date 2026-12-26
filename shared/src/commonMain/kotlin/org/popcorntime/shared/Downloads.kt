package org.popcorntime.shared

enum class DownloadPhase { QUEUED, DOWNLOADING, PAUSED, COMPLETE, ERROR }

data class Download(
    val id: String,
    val title: String,
    val source: String,
    val fileIndex: Int? = null,
    val phase: DownloadPhase = DownloadPhase.QUEUED,
    val progress: Float = 0f,
    val path: String? = null,
    val error: String? = null,
    val profileId: String = "default",
    val mediaId: String? = null,
    val titleId: String? = null,
    val automatic: Boolean = false,
    val sizeBytes: Long? = null,
)

object DownloadPolicy {
    @JvmStatic
    fun restorePhase(phase: DownloadPhase): DownloadPhase =
        if (phase == DownloadPhase.DOWNLOADING) DownloadPhase.PAUSED else phase

    @JvmStatic
    fun progress(done: Long, total: Long): Float =
        if (total <= 0) 0f else (done.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
}

interface PlaybackEngine : AutoCloseable {
    fun prepare(location: String, positionMs: Long = 0)
    fun play()
    fun pause()
    fun seek(positionMs: Long)
    fun state(): PlaybackState
    override fun close()
}
