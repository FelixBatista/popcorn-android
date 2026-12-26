// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.adapters.models

import butter.droid.base.utils.LocaleUtils

data class Option(private val name: String?, private val data: String?, private val path: String?) : Comparable<Option> {
    fun getName() = name
    fun getData() = data
    fun getPath() = path

    override fun compareTo(other: Option): Int {
        val locale = LocaleUtils.getCurrent()
        return requireNotNull(name).lowercase(locale).compareTo(requireNotNull(other.name).lowercase(locale))
    }
}
