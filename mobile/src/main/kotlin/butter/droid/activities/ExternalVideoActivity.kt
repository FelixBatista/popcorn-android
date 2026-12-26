// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import butter.droid.base.utils.LibraryStore

/** Accepts external locations without accepting caller-supplied media or ratings. */
class ExternalVideoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val location = intent.data
        if (intent.action == Intent.ACTION_VIEW && location?.scheme?.lowercase() in
            setOf("file", "content", "http", "https", "ftp") && LibraryStore.allows(this, null)) {
            startActivity(Intent(this, VideoPlayerActivity::class.java).setAction(Intent.ACTION_VIEW).setData(location)
                .addFlags(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
        finish()
    }
}
