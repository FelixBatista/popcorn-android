// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.utils

import butter.droid.base.content.UnicodeBOMInputStream
import org.mozilla.universalchardet.UniversalDetector
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.Locale

object FileUtils {
    private const val MAX_TEXT_BYTES = 16 * 1024 * 1024
    private val languageCharsets = mapOf("tr" to "ISO-8859-9", "sr" to "Windows-1250", "ro" to "ISO-8859-2")

    @JvmStatic @Throws(IOException::class)
    fun getContentsAsString(path: String): String = File(path).bufferedReader().use { reader ->
        buildString { reader.forEachLine { append(it).append('\n') } }
    }

    /** Removes a managed tree without following symbolic links. */
    @JvmStatic fun recursiveDelete(file: File) {
        val parent = file.absoluteFile.parentFile ?: return
        try {
            deleteTree(File(parent.canonicalFile, file.name))
        } catch (_: IOException) {
            // A path that cannot be resolved safely is left untouched.
        } catch (_: SecurityException) {
            // Storage can be removed or become inaccessible while cleaning it.
        }
    }

    private fun deleteTree(file: File) {
        if (file.canonicalFile == file.absoluteFile && file.isDirectory) {
            file.listFiles()?.forEach(::deleteTree)
        }
        file.delete()
    }

    @JvmStatic @JvmOverloads @Throws(IOException::class)
    fun inputstreamToCharsetString(input: InputStream, languageCode: String? = null): String {
        val bom = UnicodeBOMInputStream(input)
        bom.skipBOM()
        val detector = UniversalDetector(null)
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val count = bom.read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_TEXT_BYTES) throw IOException("Subtitle exceeds the supported size")
            if (!detector.isDone) detector.handleData(buffer, 0, count)
            output.write(buffer, 0, count)
        }
        detector.dataEnd()
        var name = detector.detectedCharset
        detector.reset()
        if (bom.getBOM() != UnicodeBOMInputStream.BOM.NONE || name.isNullOrEmpty()) {
            name = when (bom.getBOM()) {
                UnicodeBOMInputStream.BOM.UTF_32_BE -> "UTF-32BE"
                UnicodeBOMInputStream.BOM.UTF_32_LE -> "UTF-32LE"
                UnicodeBOMInputStream.BOM.UTF_16_BE -> "UTF-16BE"
                UnicodeBOMInputStream.BOM.UTF_16_LE -> "UTF-16LE"
                UnicodeBOMInputStream.BOM.UTF_8 -> "UTF-8"
                else -> "UTF-8"
            }
        } else if (name == "MACCYRILLIC") name = "Windows-1256"
        if (!name.equals("UTF-8", ignoreCase = true)) languageCharsets[languageCode?.lowercase(Locale.ROOT)]?.let { name = it }
        val charset = try { Charset.forName(name) } catch (_: IllegalArgumentException) { Charsets.UTF_8 }
        return output.toByteArray().toString(charset)
    }

    @JvmStatic @Throws(IOException::class)
    fun saveStringFile(lines: Array<String>, path: File) {
        val parent = path.absoluteFile.parentFile ?: throw IOException("Missing parent directory")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Could not create subtitle directory")
        val temporary = File.createTempFile("subtitle-", ".tmp", parent)
        try {
            temporary.bufferedWriter(Charsets.UTF_8).use { writer ->
                lines.forEach { writer.write(it); writer.newLine() }
            }
            if (!temporary.renameTo(path)) throw IOException("Could not replace subtitle file")
        } finally { temporary.delete() }
    }

    @JvmStatic fun getFileExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        val separator = maxOf(name.lastIndexOf('/'), name.lastIndexOf('\\'))
        return if (dot > separator) name.substring(dot + 1) else ""
    }

    @JvmStatic @Throws(IOException::class)
    fun copy(source: File, destination: File) {
        if (source.canonicalFile == destination.canonicalFile) return
        source.inputStream().use { input -> destination.outputStream().use { input.copyTo(it) } }
    }
}
