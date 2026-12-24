package butter.droid.base.vlc;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.MediaPlayer;

/**
 * The player reads the clock at a bounded interval. Avoid posting native clock
 * events to Android's main looper when no listener consumes them.
 */
public final class PlaybackMediaPlayer extends MediaPlayer {
    public PlaybackMediaPlayer(LibVLC libVLC) {
        super(libVLC);
    }

    @Override
    protected synchronized Event onEventNative(int type, long arg1, long arg2,
                                                 float argf, String args) {
        if (type == Event.TimeChanged || type == Event.PositionChanged) {
            return null;
        }
        return super.onEventNative(type, arg1, arg2, argf, args);
    }
}
