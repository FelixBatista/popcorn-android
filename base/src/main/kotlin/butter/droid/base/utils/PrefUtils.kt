// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import butter.droid.base.Constants
import butter.droid.base.content.ObscuredSharedPreferences

object PrefUtils {
    @JvmStatic fun getPrefs(context: Context) =
        ObscuredSharedPreferences(context, context.getSharedPreferences(Constants.PREFS_FILE, Context.MODE_PRIVATE))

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
