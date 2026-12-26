package butter.droid.base.vlc

import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.MediaPlayer

/** The UI samples the native clock at a bounded interval. */
class PlaybackMediaPlayer(libVlc: LibVLC) : MediaPlayer(libVlc) {
    @Synchronized
    protected override fun onEventNative(type: Int, arg1: Long, arg2: Long, argf: Float, args: String?): Event? {
        if (type == Event.TimeChanged || type == Event.PositionChanged) return null
        return super.onEventNative(type, arg1, arg2, argf, args)
    }
}
