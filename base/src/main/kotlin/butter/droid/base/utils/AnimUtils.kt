// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.view.View
import android.view.animation.AnimationUtils
import butter.droid.base.ButterApplication

object AnimUtils {
    @JvmStatic fun fadeIn(view: View) {
        if (view.visibility == View.VISIBLE) return
        val animation = AnimationUtils.loadAnimation(ButterApplication.getAppContext(), android.R.anim.fade_in)
        view.visibility = View.VISIBLE
        view.startAnimation(animation)
        view.requestLayout()
    }

    @JvmStatic fun fadeOut(view: View) {
        if (view.visibility == View.INVISIBLE) return
        view.startAnimation(AnimationUtils.loadAnimation(ButterApplication.getAppContext(), android.R.anim.fade_out))
        view.visibility = View.INVISIBLE
        view.requestLayout()
    }
}
