// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import butter.droid.base.BuildConfig
import butter.droid.base.ButterApplication
import timber.log.Timber
import java.util.Locale

object VersionUtils {
    @JvmStatic fun isMarshmallow() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
    @JvmStatic fun isLollipop() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
    @JvmStatic fun isJellyBean() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN

    @JvmStatic fun isAndroidTV(): Boolean =
        (ButterApplication.getAppContext().getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
            ?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

    @Suppress("DEPRECATION")
    @JvmStatic fun isUsingCorrectBuild(): Boolean {
        val abi = (if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) Build.CPU_ABI
            else Build.SUPPORTED_ABIS.firstOrNull().orEmpty()).lowercase(Locale.US)
        return BuildConfig.GIT_BRANCH.equals("local", ignoreCase = true) || abi.contains(getBuildAbi())
    }

    @Suppress("DEPRECATION")
    @JvmStatic fun getBuildAbi(): String {
        val context = ButterApplication.getAppContext()
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            when {
                info.versionName?.contains("local") == true -> "local"
                info.versionCode > 50_000_000 -> "x86"
                info.versionCode > 30_000_000 -> "arm"
                else -> "unknown"
            }
        } catch (e: PackageManager.NameNotFoundException) {
            Timber.e(e, "Could not determine build ABI")
            "unknown"
        }
    }
}
