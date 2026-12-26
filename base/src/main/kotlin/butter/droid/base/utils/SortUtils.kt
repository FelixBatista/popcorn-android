// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

object SortUtils {
    private val resolution = Regex("(?i)(\\d{3,4})p")
    private fun quality(value: String) = resolution.find(value)?.groupValues?.get(1)?.toIntOrNull()

    @JvmStatic fun sortQualities(qualities: Array<String>): Array<String> {
        qualities.sortWith { left, right ->
            val a = quality(left)
            val b = quality(right)
            when {
                a != null && b != null -> b.compareTo(a)
                a != null -> -1
                b != null -> 1
                left == "3D" && right != "3D" -> 1
                right == "3D" && left != "3D" -> -1
                else -> left.compareTo(right, ignoreCase = true)
            }
        }
        return qualities
    }
}
