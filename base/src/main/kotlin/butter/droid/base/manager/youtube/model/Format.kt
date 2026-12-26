// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.manager.youtube.model

class Format(val id: Int) {
    constructor(format: String) : this(format.substringBefore('/').toInt())
    override fun equals(other: Any?) = other is Format && id == other.id
    override fun hashCode() = id
}
