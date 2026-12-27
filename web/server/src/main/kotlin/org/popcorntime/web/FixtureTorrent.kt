package org.popcorntime.web

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Restrict offline integration fixtures to one existing local file and no network endpoints.
 * This parser is only used for an operator-supplied WEB_FIXTURES file.
 */
internal fun validateFixtureTorrent(torrent: Path, dataDirectory: Path) {
    val bytes = Files.newInputStream(torrent).use { it.readNBytes(16 * 1024 * 1024 + 1) }
    require(bytes.size in 1..16 * 1024 * 1024) { "Invalid fixture torrent size" }
    val root = BencodeReader(bytes).read() as? Map<*, *> ?: error("Invalid fixture torrent")
    require(root.keys.all { it in setOf("info", "created by", "creation date", "comment", "encoding") }) {
        "Fixture torrents cannot contain trackers or network sources"
    }
    val info = root["info"] as? Map<*, *> ?: error("Invalid fixture info")
    require(info.keys.all { it in setOf("name", "length", "piece length", "pieces", "private") }) {
        "Only single-file v1 fixture torrents are supported"
    }
    val name = (info["name"] as? ByteArray)?.toString(StandardCharsets.UTF_8) ?: error("Invalid fixture name")
    require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9 ._-]{0,199}")) && name != "." && name != "..") {
        "Invalid fixture name"
    }
    val length = info["length"] as? Long ?: error("Invalid fixture length")
    val pieceLength = info["piece length"] as? Long ?: error("Invalid fixture pieces")
    val pieces = info["pieces"] as? ByteArray ?: error("Invalid fixture pieces")
    require(length > 0 && pieceLength > 0 && pieces.size % 20 == 0 &&
        (length - 1) / pieceLength + 1 == pieces.size.toLong() / 20) { "Invalid fixture pieces" }
    val dataRoot = dataDirectory.toRealPath()
    val downloads = dataRoot.resolve("downloads").toRealPath()
    require(downloads.startsWith(dataRoot)) { "Invalid fixture downloads directory" }
    val content = downloads.resolve(name).toRealPath()
    require(content.startsWith(downloads) && Files.isRegularFile(content) && Files.size(content) == length) {
        "Fixture content must exist inside the downloads directory"
    }
}

private class BencodeReader(private val bytes: ByteArray) {
    private var offset = 0
    private var nodes = 0

    fun read(): Any {
        val result = value(0)
        require(offset == bytes.size) { "Trailing bencode data" }
        return result
    }

    private fun value(depth: Int): Any {
        require(depth <= 32 && ++nodes <= 100_000 && offset < bytes.size) { "Invalid bencode" }
        return when (bytes[offset].toInt().toChar()) {
            'i' -> {
                offset++
                val start = offset
                while (offset < bytes.size && bytes[offset] != 'e'.code.toByte()) offset++
                require(offset < bytes.size && offset - start in 1..19) { "Invalid bencode integer" }
                val result = String(bytes, start, offset - start, StandardCharsets.US_ASCII).toLong()
                offset++
                result
            }
            'l' -> {
                offset++
                val result = mutableListOf<Any>()
                while (offset < bytes.size && bytes[offset] != 'e'.code.toByte()) result.add(value(depth + 1))
                require(offset < bytes.size) { "Invalid bencode list" }
                offset++
                result
            }
            'd' -> {
                offset++
                val result = linkedMapOf<String, Any>()
                while (offset < bytes.size && bytes[offset] != 'e'.code.toByte()) {
                    val key = bytesValue().toString(StandardCharsets.UTF_8)
                    require(!result.containsKey(key)) { "Duplicate bencode key" }
                    result[key] = value(depth + 1)
                }
                require(offset < bytes.size) { "Invalid bencode dictionary" }
                offset++
                result
            }
            else -> bytesValue()
        }
    }

    private fun bytesValue(): ByteArray {
        val start = offset
        while (offset < bytes.size && bytes[offset].toInt().toChar() in '0'..'9') offset++
        require(offset < bytes.size && bytes[offset] == ':'.code.toByte() && offset - start in 1..8) {
            "Invalid bencode string"
        }
        val length = String(bytes, start, offset - start, StandardCharsets.US_ASCII).toInt()
        offset++
        require(length >= 0 && length <= bytes.size - offset) { "Invalid bencode string size" }
        val result = bytes.copyOfRange(offset, offset + length)
        offset += length
        return result
    }
}
