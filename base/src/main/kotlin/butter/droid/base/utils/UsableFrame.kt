// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.app.Activity
import android.view.ViewTreeObserver

/** Reports the first drawn catalog frame once its controls have been initialized. */
fun Activity.reportUsableFrame() {
    val decor = window.decorView
    val observer = decor.viewTreeObserver
    observer.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
        private var reported = false
        override fun onDraw() {
            if (reported) return
            reported = true
            if (!isFinishing && !isDestroyed) reportFullyDrawn()
            // Removing a draw listener during dispatch is not supported.
            decor.post {
                if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnDrawListener(this)
            }
        }
    })
}
