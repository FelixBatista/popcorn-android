// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.events

class ConfigureSubtitleEvent
class PausePlaybackEvent
class ScaleVideoEvent
class StartPlaybackEvent

data class PlaybackProgressChangedEvent(val currentTime: Long, val duration: Long)

data class StreamProgressChangedEvent(val bufferedTime: Long) {
    init { require(bufferedTime >= 0) { "Buffered time must be nonnegative" } }
}

data class ToggleSubtitleEvent(val isEnabled: Boolean)
data class UpdatePlaybackStateEvent(val isPlaying: Boolean)

class SeekForwardEvent {
    var seek = MINIMUM_SEEK_SPEED
        set(value) {
            require(value >= 0) { "Seek speed must be nonnegative" }
            field = value
        }

    companion object { const val MINIMUM_SEEK_SPEED = 2000 }
}

class SeekBackwardEvent {
    private var magnitude = MINIMUM_SEEK_SPEED
    val seek: Int get() = -magnitude

    fun setSeek(seek: Int) {
        require(seek >= 0) { "Seek speed must be nonnegative" }
        magnitude = seek
    }

    companion object { const val MINIMUM_SEEK_SPEED = 2000 }
}
