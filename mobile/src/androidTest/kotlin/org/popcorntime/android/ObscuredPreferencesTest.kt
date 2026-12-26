package org.popcorntime.android

import android.content.Context
import android.provider.Settings
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.content.ObscuredSharedPreferences
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.PBEParameterSpec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ObscuredPreferencesTest {
    @Test fun readsLegacyValuesWithoutClearingOtherKeysOnCorruption() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val raw = context.getSharedPreferences("legacy_preferences_test", Context.MODE_PRIVATE)
        val password = charArrayOf(0x9d.toChar(), 0xd9.toChar(), 1.toChar(), 0xaf.toChar(),
            0xbb.toChar(), 0x23.toChar(), 0x12.toChar(), 0xed.toChar())
        val key = SecretKeyFactory.getInstance("PBEWithMD5AndDES").generateSecret(PBEKeySpec(password))
        val salt = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).toByteArray()
        fun legacy(value: String): String {
            val cipher = Cipher.getInstance("PBEWithMD5AndDES")
            cipher.init(Cipher.ENCRYPT_MODE, key, PBEParameterSpec(salt, 20))
            return Base64.encodeToString(cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
        }
        try {
            raw.edit().clear().putString("name", legacy("test")).putString("count", legacy("42"))
                .putString("enabled", legacy("true")).putString("corrupt", "%%%").commit()
            val preferences = ObscuredSharedPreferences(context, raw)
            assertEquals("test", preferences.getString("name", null))
            assertEquals(42, preferences.getInt("count", 0))
            assertTrue(preferences.getBoolean("enabled", false))
            assertEquals("fallback", preferences.getString("corrupt", "fallback"))
            assertEquals("test", preferences.getString("name", null))
            preferences.edit().putString("name", "updated").commit()
            assertEquals(legacy("updated"), raw.getString("name", null))
        } finally { raw.edit().clear().commit(); password.fill(0.toChar()) }
    }
}
