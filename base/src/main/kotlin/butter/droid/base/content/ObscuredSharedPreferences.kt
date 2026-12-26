// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.PBEParameterSpec

/**
 * Reads the legacy obfuscated preference format. This format provides no security
 * against an attacker with access to the application or its data.
 */
class ObscuredSharedPreferences(context: Context, private val delegate: SharedPreferences) :
    SharedPreferences by delegate {
    private val salt by lazy {
        requireNotNull(Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID))
            .toByteArray(Charsets.UTF_8)
    }

    override fun getAll(): Map<String, *> = delegate.all.mapValues { (_, value) ->
        if (value is String) decode(value) else value
    }

    override fun getString(key: String?, defValue: String?): String? =
        delegate.getString(key, null)?.let(::decode) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        delegate.getString(key, null)?.let(::decode)?.toBooleanStrictOrNull() ?: defValue
    override fun getInt(key: String?, defValue: Int): Int =
        delegate.getString(key, null)?.let(::decode)?.toIntOrNull() ?: defValue
    override fun getLong(key: String?, defValue: Long): Long =
        delegate.getString(key, null)?.let(::decode)?.toLongOrNull() ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float =
        delegate.getString(key, null)?.let(::decode)?.toFloatOrNull() ?: defValue

    override fun edit(): Editor = Editor(delegate.edit())

    inner class Editor(private val editor: SharedPreferences.Editor) : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?): Editor = apply { editor.putString(key, encode(value.orEmpty())) }
        override fun putBoolean(key: String?, value: Boolean): Editor = putString(key, value.toString())
        override fun putInt(key: String?, value: Int): Editor = putString(key, value.toString())
        override fun putLong(key: String?, value: Long): Editor = putString(key, value.toString())
        override fun putFloat(key: String?, value: Float): Editor = putString(key, value.toString())
        override fun putStringSet(key: String?, values: MutableSet<String>?): Editor = apply { editor.putStringSet(key, values) }
        override fun remove(key: String?): Editor = apply { editor.remove(key) }
        override fun clear(): Editor = apply { editor.clear() }
        override fun commit() = editor.commit()
        override fun apply() = editor.apply()
    }

    private fun encode(value: String): String =
        Base64.encodeToString(cipher(Cipher.ENCRYPT_MODE).doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)

    private fun decode(value: String): String? = try {
        String(cipher(Cipher.DECRYPT_MODE).doFinal(Base64.decode(value, Base64.DEFAULT)), Charsets.UTF_8)
    } catch (_: Exception) {
        // A corrupt value must never erase the rest of the user's preferences.
        null
    }

    private fun cipher(mode: Int) = Cipher.getInstance(ALGORITHM).apply {
        init(mode, key, PBEParameterSpec(salt, 20))
    }

    private companion object {
        const val ALGORITHM = "PBEWithMD5AndDES"
        val key: SecretKey by lazy {
            val password = charArrayOf(0x9d.toChar(), 0xd9.toChar(), 1.toChar(), 0xaf.toChar(),
                0xbb.toChar(), 0x23.toChar(), 0x12.toChar(), 0xed.toChar())
            val spec = PBEKeySpec(password)
            try { SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec) }
            // Android 5's provider retains the spec in the generated key. Clearing it
            // here makes every later cipher initialization fail on that platform.
            finally { password.fill(0.toChar()) }
        }
    }
}
