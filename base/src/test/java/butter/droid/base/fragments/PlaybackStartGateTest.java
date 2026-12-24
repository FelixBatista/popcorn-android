package butter.droid.base.fragments;

import org.junit.Test;

import static org.junit.Assert.*;

public class PlaybackStartGateTest {
    @Test public void startsWhenServerIsReadyWithoutSubtitles() {
        PlaybackStartGate gate = new PlaybackStartGate();
        assertNull(gate.getReadyLocation());
        gate.serverReady("http://localhost/video");
        assertEquals("http://localhost/video", gate.getReadyLocation());
    }

    @Test public void resumesWhenSubtitlesFinishAfterServerIsReady() {
        PlaybackStartGate gate = new PlaybackStartGate();
        gate.subtitlesStarted();
        gate.serverReady("http://localhost/video");
        assertNull(gate.getReadyLocation());
        gate.subtitlesFinished();
        assertEquals("http://localhost/video", gate.getReadyLocation());
    }

    @Test public void waitsForServerWhenSubtitlesFinishFirst() {
        PlaybackStartGate gate = new PlaybackStartGate();
        gate.subtitlesStarted();
        gate.subtitlesFinished();
        assertNull(gate.getReadyLocation());
        gate.serverReady("");
        assertNull(gate.getReadyLocation());
        gate.serverReady("http://localhost/video");
        assertEquals("http://localhost/video", gate.getReadyLocation());
    }
}
