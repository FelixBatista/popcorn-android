// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.compat

import android.os.Build

abstract class Compatibility {
    companion object {
        @JvmStatic protected fun hasApi(apiLevel: Int) = Build.VERSION.SDK_INT >= apiLevel
        @JvmStatic protected fun upToApi(apiLevel: Int) = apiLevel < 1 || Build.VERSION.SDK_INT <= apiLevel
        @JvmStatic protected fun getApi() = Build.VERSION.SDK_INT
    }
}
