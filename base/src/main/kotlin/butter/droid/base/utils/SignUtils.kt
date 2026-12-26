// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.content.pm.PackageManager
import android.util.Base64
import java.security.MessageDigest

object SignUtils {
    private val signatures = setOf("00phZ568ikxfwglO+VVC1qLQCq3DjA7/K970qP00i0Q=", "RjdMyRUrPzkCPaFHCZ9c4Ip40JHCkw3LpMG3p97+zcA=")
    @Suppress("DEPRECATION")
    @JvmStatic fun checkAppSignature(context: Context): Int = try {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        if (info.signatures.orEmpty().any { signature ->
            val digest = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
            Base64.encodeToString(digest, Base64.NO_WRAP) in signatures
        }) 0 else 1
    } catch (_: Exception) { 1 }
}
