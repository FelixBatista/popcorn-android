// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.content.pm.PackageManager

object PackageUtils {
    @JvmStatic fun isInstalled(context: Context, packageName: String): Boolean =
        context.packageManager.getInstalledApplications(PackageManager.GET_META_DATA).any { it.packageName == packageName }
}
