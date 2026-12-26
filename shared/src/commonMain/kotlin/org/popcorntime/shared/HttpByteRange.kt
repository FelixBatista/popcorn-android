package org.popcorntime.shared

/** A single inclusive HTTP byte range within a known file length. */
data class HttpByteRange(val start: Long, val endInclusive: Long) {
    val length: Long get() = endInclusive - start + 1

    companion object {
        private val pattern = Regex("bytes=([0-9]*)-([0-9]*)", RegexOption.IGNORE_CASE)

        /** Returns null for malformed, multiple or unsatisfiable ranges. */
        fun parse(header: String, size: Long): HttpByteRange? {
            if (size <= 0) return null
            val match = pattern.matchEntire(header.trim()) ?: return null
            val first = match.groupValues[1]
            val last = match.groupValues[2]
            if (first.isEmpty()) {
                val suffix = last.toLongOrNull() ?: return null
                if (suffix <= 0) return null
                return HttpByteRange(size - minOf(size, suffix), size - 1)
            }
            val start = first.toLongOrNull() ?: return null
            val end = if (last.isEmpty()) size - 1 else last.toLongOrNull()?.coerceAtMost(size - 1) ?: return null
            if (start >= size || end < start) return null
            return HttpByteRange(start, end)
        }
    }
}
