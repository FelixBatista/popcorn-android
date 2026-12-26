package org.popcorntime.desktop

import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** Creates a silent, synthetic MJPEG AVI with an index for seek testing. */
internal object SyntheticAvi {
    private class Bytes {
        private val out = ByteArrayOutputStream()
        fun four(value: String) { out.write(value.toByteArray(Charsets.US_ASCII)) }
        fun int(value: Int) { repeat(4) { out.write(value ushr (8 * it) and 255) } }
        fun short(value: Int) { repeat(2) { out.write(value ushr (8 * it) and 255) } }
        fun raw(value: ByteArray) { out.write(value) }
        fun chunk(name: String, data: ByteArray) {
            four(name); int(data.size); raw(data)
            if (data.size % 2 != 0) raw(byteArrayOf(0))
        }
        fun list(type: String, data: ByteArray) {
            chunk("LIST", bytes { four(type); raw(data) })
        }
        fun result() = out.toByteArray()
    }
    private fun bytes(build: Bytes.() -> Unit) = Bytes().apply(build).result()

    fun write(path: Path) {
        val width = 160
        val height = 90
        val frames = 250
        val image = BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR)
        val pixels = (image.raster.dataBuffer as DataBufferByte).data
        val movie = Bytes()
        val index = Bytes()
        var offset = 4
        repeat(frames) { frame ->
            for (i in pixels.indices) pixels[i] = ((i / 3 + frame * 3) % 256).toByte()
            val jpeg = ByteArrayOutputStream().use { out ->
                ImageIO.write(image, "jpeg", out)
                out.toByteArray()
            }
            movie.chunk("00dc", jpeg)
            index.four("00dc"); index.int(0x10); index.int(offset); index.int(jpeg.size)
            offset += 8 + jpeg.size + jpeg.size % 2
        }
        val aviHeader = bytes {
            int(40_000); int(0); int(0); int(0x10); int(frames); int(0); int(1); int(0)
            int(width); int(height); repeat(4) { int(0) }
        }
        val streamHeader = bytes {
            four("vids"); four("MJPG"); int(0); short(0); short(0); int(0)
            int(1); int(25); int(0); int(frames); int(0); int(-1); int(0)
            short(0); short(0); short(width); short(height)
        }
        val format = bytes {
            int(40); int(width); int(height); short(1); short(24); four("MJPG")
            int(width * height * 3); int(0); int(0); int(0); int(0)
        }
        val headers = bytes {
            chunk("avih", aviHeader)
            list("strl", bytes { chunk("strh", streamHeader); chunk("strf", format) })
        }
        val avi = bytes {
            four("AVI "); list("hdrl", headers); list("movi", movie.result()); chunk("idx1", index.result())
        }
        Files.newOutputStream(path).use { out ->
            out.write(bytes { four("RIFF"); int(avi.size); raw(avi) })
        }
    }
}
