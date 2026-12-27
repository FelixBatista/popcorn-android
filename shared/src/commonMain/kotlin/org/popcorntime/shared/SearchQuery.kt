package org.popcorntime.shared

/** Normalizes a query for searching while leaving the editable text untouched. */
object SearchQuery {
    fun normalize(value: String): String = buildString {
        var pendingSpace = false
        for (char in value) {
            if (char.isWhitespace()) {
                pendingSpace = isNotEmpty()
            } else {
                if (pendingSpace) append(' ')
                append(char)
                pendingSpace = false
            }
        }
    }
}
