// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content.preferences

import android.content.Context
import butter.droid.base.utils.PrefUtils

/** A settings row and its stored value. Section headers have no preference key. */
class PrefItem private constructor(private val context: Context) {
    var iconResource: Int = 0
        private set
    private var titleResource: Int = 0
    var prefKey: String? = null
        private set
    var defaultValue: Any? = null
        private set
    private var clickListener: OnClickListener? = null
    private var subtitleGenerator: SubtitleGenerator? = null
    private var next = false

    val title: String get() = context.getString(titleResource)
    val value: Any get() {
        val key = prefKey ?: return defaultValue ?: ""
        return when (val default = defaultValue) {
            is Int -> PrefUtils.get(context, key, default)
            is Long -> PrefUtils.get(context, key, default)
            is Boolean -> PrefUtils.get(context, key, default)
            else -> PrefUtils.get(context, key, default?.toString().orEmpty())
        }
    }
    val subtitle: String get() = subtitleGenerator?.get(this).orEmpty()
    val isClickable: Boolean get() = clickListener != null
    val isTitle: Boolean get() = prefKey == null
    fun hasNext() = next
    fun onClick() = clickListener?.onClick(this)

    fun saveValue(value: Any?) {
        val key = prefKey ?: return
        if (value == null) return
        when (defaultValue) {
            is Int -> if (value is Int) PrefUtils.save(context, key, value)
            is Long -> if (value is Long) PrefUtils.save(context, key, value)
            is Boolean -> if (value is Boolean) PrefUtils.save(context, key, value)
            else -> PrefUtils.save(context, key, value.toString())
        }
    }

    fun clearValue() = prefKey?.let { PrefUtils.remove(context, it) }

    fun interface OnClickListener { fun onClick(item: PrefItem) }
    fun interface SubtitleGenerator { fun get(item: PrefItem): String }

    class Builder(context: Context) {
        private val item = PrefItem(context)
        fun setIconResource(value: Int) = apply { item.iconResource = value }
        fun setTitleResource(value: Int) = apply { item.titleResource = value }
        fun setPreferenceKey(value: String?) = apply { item.prefKey = value }
        fun setDefaultValue(value: Any?) = apply { item.defaultValue = value }
        fun setOnClickListener(value: OnClickListener?) = apply { item.clickListener = value }
        fun setSubtitleGenerator(value: SubtitleGenerator?) = apply { item.subtitleGenerator = value }
        fun hasNext(value: Boolean) = apply { item.next = value }
        fun build() = item
    }

    companion object {
        @JvmStatic fun newBuilder(context: Context) = Builder(context)
    }
}
