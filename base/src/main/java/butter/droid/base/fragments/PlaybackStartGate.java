package butter.droid.base.fragments;

/** Coordinates the stream URL and an optional subtitle download. */
final class PlaybackStartGate {
    private String location;
    private boolean waitingForSubtitles;

    void serverReady(String location) {
        this.location = location == null || location.isEmpty() ? null : location;
    }

    void subtitlesStarted() { waitingForSubtitles = true; }
    void subtitlesFinished() { waitingForSubtitles = false; }
    String getLocation() { return location; }
    String getReadyLocation() { return waitingForSubtitles ? null : location; }
}
