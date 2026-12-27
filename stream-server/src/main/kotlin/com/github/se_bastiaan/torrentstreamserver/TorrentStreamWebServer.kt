package com.github.se_bastiaan.torrentstreamserver

import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstreamserver.nanohttpd.NanoHTTPD
import com.github.se_bastiaan.torrentstreamserver.nanohttpd.NanoHTTPD.IHTTPSession
import com.github.se_bastiaan.torrentstreamserver.nanohttpd.NanoHTTPD.Response
import com.github.se_bastiaan.torrentstreamserver.nanohttpd.SimpleWebServer
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import org.popcorntime.shared.HttpByteRange

/** HEAD has GET's headers without opening or repositioning a torrent reader. */
internal fun streamResponseBody(method: NanoHTTPD.Method, open: () -> InputStream): InputStream =
    if (method == NanoHTTPD.Method.HEAD) ByteArrayInputStream(ByteArray(0)) else open()

/** Serves verified torrent data and optional subtitles to the player or a casting device. */
class TorrentStreamWebServer(host: String?, port: Int) : SimpleWebServer(host, port, true) {
    private val access = StreamAccessPath()
    @Volatile private var torrent: Torrent? = null
    @Volatile private var srtSubtitleFile: File? = null
    @Volatile private var vttSubtitleFile: File? = null

    private val extensions = listOf(FileType.MP4, FileType.AVI, FileType.MKV, FileType.WEBM,
        FileType.MOV, FileType.MPEG, FileType.TS, FileType.WMV, FileType.FLV, FileType.BINARY)
        .associateBy { it.extension } + mapOf("3gp" to FileType.MP4, "m4v" to FileType.MP4,
        "mpg" to FileType.MPEG, "m2ts" to FileType.TS)

    fun setVideoTorrent(value: Torrent?) { torrent = value }
    fun setSrtSubtitleLocation(value: File?) { srtSubtitleFile = value }
    fun setVttSubtitleLocation(value: File?) { vttSubtitleFile = value }

    fun getStreamUrl(): String? {
        val file = torrent?.videoFile ?: return null
        val extension = file.extension.lowercase(Locale.ROOT).takeIf { it in extensions } ?: "bin"
        val host = hostname?.takeUnless { it == "0.0.0.0" } ?: "127.0.0.1"
        return "http://$host:$listeningPort${access.path("video.$extension")}"
    }

    override fun serve(session: IHTTPSession): Response {
        if (session.method != NanoHTTPD.Method.GET && session.method != NanoHTTPD.Method.HEAD)
            return getForbiddenResponse("Unsupported method")
        val current = torrent ?: return getNotFoundResponse()
        val uri = session.uri
        val extension = current.videoFile.extension.lowercase(Locale.ROOT).takeIf { it in extensions } ?: "bin"
        val type = extensions[extension]
        if (type != null && access.matches(uri, "video.$extension")) {
            return serveTorrent(current, session, type).also { type.setHeaders(it) }
        }
        val subtitleType = when {
            access.matches(uri, "video.srt") -> FileType.SRT
            access.matches(uri, "video.vtt") -> FileType.VTT
            else -> return getForbiddenResponse("Unsupported location")
        }
        val file = if (subtitleType == FileType.SRT) srtSubtitleFile else vttSubtitleFile
        return if (file == null || !file.isFile) getNotFoundResponse()
        else serveFile(uri, session.headers, file, subtitleType.mimeType).also { subtitleType.setHeaders(it) }
    }

    private fun serveTorrent(torrent: Torrent, session: IHTTPSession, type: FileType): Response {
        val size = torrent.videoSize
        val etag = "\"" + (torrent.videoFile.absolutePath + size).hashCode().toUInt().toString(16) + "\""
        val headers = session.headers
        if (headers["if-none-match"] == "*" || headers["if-none-match"] == etag) {
            return NanoHTTPD.newFixedLengthResponse(Response.Status.NOT_MODIFIED, type.mimeType, "")
                .also { it.addHeader("ETag", etag) }
        }
        val rangeHeader = headers["range"]?.takeIf { headers["if-range"] == null || headers["if-range"] == etag }
        val range = rangeHeader?.let { HttpByteRange.parse(it, size) }
        if (size <= 0 || (rangeHeader != null && range == null)) {
            return NanoHTTPD.newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, NanoHTTPD.MIME_PLAINTEXT, "")
                .also { it.addHeader("Content-Range", "bytes */$size"); it.addHeader("ETag", etag) }
        }
        val start = range?.start ?: 0L
        val length = range?.length ?: size
        return try {
            // Demuxers often open a short end-of-file index probe alongside the
            // main stream. Keep that probe from replacing playback priorities.
            val probe = start > 0 && size - start <= 8 * 1024 * 1024L && length <= 8 * 1024 * 1024L
            // HEAD must never open a reader or change the playback priorities.
            val input = streamResponseBody(session.method) { torrent.getVideoStream(start, length, probe) }
            val status = if (range == null) Response.Status.OK else Response.Status.PARTIAL_CONTENT
            NanoHTTPD.newFixedLengthResponse(status, type.mimeType, input, length).also {
                it.addHeader("Accept-Ranges", "bytes")
                it.addHeader("ETag", etag)
                if (range != null) it.addHeader("Content-Range", "bytes ${range.start}-${range.endInclusive}/$size")
            }
        } catch (_: IOException) {
            NanoHTTPD.newFixedLengthResponse(Response.Status.FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT, "Forbidden")
        }
    }
}
