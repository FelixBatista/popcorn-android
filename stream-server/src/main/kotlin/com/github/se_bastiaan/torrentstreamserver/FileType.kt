package com.github.se_bastiaan.torrentstreamserver

import com.github.se_bastiaan.torrentstreamserver.nanohttpd.NanoHTTPD.Response

class FileType private constructor(
    @JvmField val extension: String,
    @JvmField val mimeType: String,
    @JvmField val dlnaContentFeatures: String,
    @JvmField val dlnaTransferMode: String,
) {
    @JvmOverloads
    fun setHeaders(response: Response, subtitlesLocation: String? = null) {
        response.addHeader("contentFeatures.dlna.org", dlnaContentFeatures)
        response.addHeader("TransferMode.DLNA.ORG", dlnaTransferMode)
        response.addHeader("DAAP-Server", "iTunes/11.0.5 (OS X)")
        response.addHeader("Last-Modified", "2015-01-01T10:00:00Z")
        response.setMimeType(mimeType)
        if (subtitlesLocation != null) response.addHeader("CaptionInfo.sec", subtitlesLocation)
    }

    companion object {
        private fun video(extension: String, mime: String, profile: String = "*") =
            FileType(extension, mime, profile, "Streaming")

        @JvmField val MP4 = video("mp4", "video/mp4", "DLNA.ORG_PN=AVC_MP4_BL_L3L_SD_AAC;DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        @JvmField val AVI = video("avi", "video/x-msvideo", MP4.dlnaContentFeatures)
        @JvmField val MKV = video("mkv", "video/x-matroska", "DLNA.ORG_PN=AVC_MKV_MP_HD_AC3;DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        @JvmField val WEBM = video("webm", "video/webm")
        @JvmField val MOV = video("mov", "video/quicktime")
        @JvmField val MPEG = video("mpeg", "video/mpeg")
        @JvmField val TS = video("ts", "video/mp2t")
        @JvmField val WMV = video("wmv", "video/x-ms-wmv")
        @JvmField val FLV = video("flv", "video/x-flv")
        @JvmField val BINARY = video("bin", "application/octet-stream")
        @JvmField val SRT = FileType("srt", "application/x-subrip", "*", "")
        @JvmField val VTT = FileType("vtt", "text/vtt", "*", "")
    }
}
