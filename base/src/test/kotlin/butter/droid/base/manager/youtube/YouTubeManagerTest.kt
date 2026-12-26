// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.manager.youtube
import org.junit.Assert.*
import org.junit.Test

class YouTubeManagerTest {
    private val manager = YouTubeManager()
    @Test fun recognizesSupportedVideoLinks() {
        val id = "Abc_123-Xyz"
        listOf("https://www.youtube.com/watch?x=1&v=$id", "https://youtu.be/$id?t=12",
            "https://www.youtube.com/embed/$id", "https://m.youtube.com/shorts/$id").forEach {
            assertEquals(id, manager.getYouTubeVideoId(it))
        }
    }
    @Test fun rejectsInvalidAndUnrelatedLinks() {
        listOf(null, "https://youtube.com.example.org/watch?v=Abc_123-Xyz",
            "https://www.youtube.com/watch?v=short", "https://user@www.youtube.com/watch?v=Abc_123-Xyz").forEach {
            assertFalse(manager.isYouTubeUrl(it))
        }
    }
}
