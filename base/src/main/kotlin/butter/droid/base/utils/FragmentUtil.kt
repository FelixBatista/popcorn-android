// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import androidx.fragment.app.Fragment

object FragmentUtil {
    @JvmStatic fun isNotAdded(fragment: Fragment): Boolean =
        !fragment.isAdded || fragment.isDetached || fragment.activity?.isFinishing != false
}
