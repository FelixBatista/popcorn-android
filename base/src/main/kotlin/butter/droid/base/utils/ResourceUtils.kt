// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.content.res.Resources
import android.util.TypedValue

object ResourceUtils {
    @JvmStatic fun resolveThemeAttribute(context: Context, attrId: Int) =
        TypedValue().also { context.theme.resolveAttribute(attrId, it, true) }

    @JvmStatic fun getAttributeDimension(context: Context, theme: Resources.Theme, resId: Int): Float {
        val value = TypedValue()
        if (!theme.resolveAttribute(resId, value, true) || value.type != TypedValue.TYPE_DIMENSION)
            throw Resources.NotFoundException("Resource ID #0x${resId.toString(16)} is not a dimension")
        return value.getDimension(context.resources.displayMetrics)
    }
}
