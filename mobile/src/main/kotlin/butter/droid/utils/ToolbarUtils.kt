// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.utils

import android.content.Context
import androidx.appcompat.widget.Toolbar
import butter.droid.R

object ToolbarUtils {
    /** Restores the toolbar height after a configuration change. */
    @JvmStatic fun updateToolbarHeight(context: Context, toolbar: Toolbar) {
        toolbar.layoutParams = toolbar.layoutParams.apply {
            height = context.resources.getDimensionPixelSize(R.dimen.abc_action_bar_default_height_material)
        }
    }
}
