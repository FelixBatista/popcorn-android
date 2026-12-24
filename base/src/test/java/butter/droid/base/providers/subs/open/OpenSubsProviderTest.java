package butter.droid.base.providers.subs.open;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.*;

public class OpenSubsProviderTest {
    @Test public void normalizesImdbIds() {
        assertEquals("133093", OpenSubsProvider.numericImdbId("tt0133093"));
        assertNull(OpenSubsProvider.numericImdbId("ttbad"));
        assertNull(OpenSubsProvider.numericImdbId(null));
    }

    @Test public void choosesMostDownloadedFilePerLanguage() throws Exception {
        String json = "{\"data\":["
                + "{\"attributes\":{\"language\":\"pt-br\",\"download_count\":2,\"files\":[{\"file_id\":10}]}},"
                + "{\"attributes\":{\"language\":\"pt-br\",\"download_count\":9,\"files\":[{\"file_id\":11}]}},"
                + "{\"attributes\":{\"language\":\"en\",\"files\":[]}},"
                + "{\"attributes\":{\"language\":\"../bad\",\"files\":[{\"file_id\":12}]}}]}";
        Map<String, String> subtitles = OpenSubsProvider.parseSubtitles(new ObjectMapper().readTree(json));
        assertEquals(1, subtitles.size());
        assertEquals("opensubtitles-file:11", subtitles.get("pt-br"));
    }
}
