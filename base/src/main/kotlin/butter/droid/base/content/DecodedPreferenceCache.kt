// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content

/** Caches small decoded values by ciphertext, so edits are visible immediately. */
internal class DecodedPreferenceCache(
    private val capacity: Int = 128,
    private val maxEncodedLength: Int = 4096
) {
    private val values = object : LinkedHashMap<String, String?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>): Boolean = size > capacity
    }

    fun getOrDecode(encoded: String, decode: (String) -> String?): String? {
        // Large values such as the DHT data should not be retained in this cache.
        if (encoded.length > maxEncodedLength) return decode(encoded)
        synchronized(values) {
            if (values.containsKey(encoded)) return values[encoded]
        }
        val decoded = decode(encoded)
        synchronized(values) { values[encoded] = decoded }
        return decoded
    }
}
