package butter.droid.base.providers.media

import okhttp3.ResponseBody
import java.io.IOException

/** Bounds untrusted catalog responses before the legacy JSON mapper reads them. */
internal object CatalogJson {
    private const val MAX_BYTES = 4L * 1024 * 1024
    private const val MAX_DEPTH = 128

    @JvmStatic fun read(body: ResponseBody): String {
        if (body.contentLength() > MAX_BYTES || body.source().request(MAX_BYTES + 1)) {
            throw IOException("Catalog response exceeds size limit")
        }
        val json = body.string()
        var depth = 0
        var quoted = false
        var escaped = false
        for (char in json) {
            if (quoted) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == '"') quoted = false
            } else when (char) {
                '"' -> quoted = true
                '{', '[' -> if (++depth > MAX_DEPTH) throw IOException("Catalog response is too deeply nested")
                '}', ']' -> depth--
            }
        }
        return json
    }
}
