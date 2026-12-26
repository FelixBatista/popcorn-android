// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.content.Intent
import android.net.Uri

object IntentUtils {
    @Suppress("UNUSED_PARAMETER")
    @JvmStatic fun getBrowserIntent(context: Context, url: String): Intent {
        require(url.isNotEmpty()) { "URL cannot be empty" }
        return Intent(Intent.ACTION_VIEW, Uri.parse(url))
    }

    @Suppress("UNUSED_PARAMETER")
    @JvmStatic fun getSendIntent(context: Context, title: String, text: String): Intent {
        require(title.isNotEmpty() && text.isNotEmpty()) { "Title and text cannot be empty" }
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        return Intent.createChooser(intent, title)
    }
}
