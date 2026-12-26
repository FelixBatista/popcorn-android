package butter.droid.base.vlc

import android.content.Context
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.utils.PrefUtils
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.util.VLCUtil

/** Each player owns and releases its LibVLC instance. */
object VLCInstance {
    @JvmStatic fun get(context: Context): LibVLC {
        val app = context.applicationContext
        check(VLCUtil.hasCompatibleCPU(app)) { "LibVLC initialization failed: " + VLCUtil.getErrorMsg() }
        val chroma = PrefUtils.get(app, Prefs.PIXEL_FORMAT, "RV16")
        return LibVLC(app, VLCOptions.getLibOptions(app, true, "UTF-8", true, chroma, false))
    }

    @JvmStatic fun hasCompatibleCPU(context: Context) = VLCUtil.hasCompatibleCPU(context.applicationContext)
}
