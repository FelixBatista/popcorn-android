package butter.droid.base.manager.youtube;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class YouTubeManagerTest {
    private final YouTubeManager manager = new YouTubeManager();

    @Test
    public void recognizesSupportedVideoLinks() {
        String id = "Abc_123-Xyz";
        assertEquals(id, manager.getYouTubeVideoId("https://www.youtube.com/watch?x=1&v=" + id));
        assertEquals(id, manager.getYouTubeVideoId("https://youtu.be/" + id + "?t=12"));
        assertEquals(id, manager.getYouTubeVideoId("https://www.youtube.com/embed/" + id));
        assertEquals(id, manager.getYouTubeVideoId("https://m.youtube.com/shorts/" + id));
    }

    @Test
    public void rejectsInvalidAndUnrelatedLinks() {
        assertFalse(manager.isYouTubeUrl(null));
        assertFalse(manager.isYouTubeUrl("https://youtube.com.example.org/watch?v=Abc_123-Xyz"));
        assertFalse(manager.isYouTubeUrl("https://www.youtube.com/watch?v=short"));
        assertFalse(manager.isYouTubeUrl("https://user@www.youtube.com/watch?v=Abc_123-Xyz"));
    }
}
