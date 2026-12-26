// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.content.SharedPreferences
import butter.droid.base.Constants
import butter.droid.base.content.ObscuredSharedPreferences

object PrefUtils {
    private data class CachedPreferences(val delegate: SharedPreferences, val wrapper: ObscuredSharedPreferences)
    @Volatile private var cachedPreferences: CachedPreferences? = null

    @JvmStatic fun getPrefs(context: Context): ObscuredSharedPreferences {
        val delegate = context.getSharedPreferences(Constants.PREFS_FILE, Context.MODE_PRIVATE)
        cachedPreferences?.takeIf { it.delegate === delegate }?.let { return it.wrapper }
        return synchronized(this) {
            cachedPreferences?.takeIf { it.delegate === delegate }?.wrapper
                ?: ObscuredSharedPreferences(context.applicationContext ?: context, delegate).also {
                    cachedPreferences = CachedPreferences(delegate, it)
                }
        }
    }

    @JvmStatic fun clear(context: Context) { getPrefs(context).edit().clear().apply() }
    @JvmStatic fun remove(context: Context, key: String) { getPrefs(context).edit().remove(key).apply() }
    @JvmStatic fun contains(context: Context, key: String) = getPrefs(context).contains(key)
    @JvmStatic fun save(context: Context, key: String, value: String?) { getPrefs(context).edit().putString(key, value).apply() }
    @JvmStatic fun save(context: Context, key: String, value: Boolean) { getPrefs(context).edit().putBoolean(key, value).apply() }
    @JvmStatic fun save(context: Context, key: String, value: Long) { getPrefs(context).edit().putLong(key, value).apply() }
    @JvmStatic fun save(context: Context, key: String, value: Int) { getPrefs(context).edit().putInt(key, value).apply() }
    @JvmStatic fun get(context: Context, key: String, defaultValue: String): String =
        getPrefs(context).getString(key, defaultValue) ?: defaultValue
    @JvmStatic fun get(context: Context, key: String, defaultValue: Boolean) = getPrefs(context).getBoolean(key, defaultValue)
    @JvmStatic fun get(context: Context, key: String, defaultValue: Long) = getPrefs(context).getLong(key, defaultValue)
    @JvmStatic fun get(context: Context, key: String, defaultValue: Int) = getPrefs(context).getInt(key, defaultValue)
}
