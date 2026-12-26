// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.providers.subs.open
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.Assert.*
import org.junit.Test

class OpenSubsProviderTest {
    @Test fun normalizesImdbIds() {
        assertEquals("133093", OpenSubsProvider.numericImdbId("tt0133093"))
        assertNull(OpenSubsProvider.numericImdbId("ttbad"))
        assertNull(OpenSubsProvider.numericImdbId(null))
    }
    @Test fun choosesMostDownloadedFilePerLanguage() {
        val json = """{"data":[
            {"attributes":{"language":"pt-br","download_count":2,"files":[{"file_id":10}]}},
            {"attributes":{"language":"pt-br","download_count":9,"files":[{"file_id":11}]}},
            {"attributes":{"language":"en","files":[]}},
            {"attributes":{"language":"../bad","files":[{"file_id":12}]}}]}"""
        val subtitles = OpenSubsProvider.parseSubtitles(ObjectMapper().readTree(json))
        assertEquals(1, subtitles.size)
        assertEquals("opensubtitles-file:11", subtitles["pt-br"])
    }
}
