// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.os.Handler
import android.os.Looper

object ThreadUtils {
    @JvmStatic fun runOnUiThread(runnable: Runnable) {
        val main = Looper.getMainLooper()
        if (Thread.currentThread() == main.thread) runnable.run() else Handler(main).post(runnable)
    }
}
