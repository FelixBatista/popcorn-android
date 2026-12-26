package butter.droid.base.providers.media

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class CatalogJsonTest {
    @Test fun permitsBracketsAndEscapesInsideStrings() {
        val json = """{"name":"[\\\"{value}\\\"]","items":[{}]}"""
        assertEquals(json, CatalogJson.read(json.toResponseBody()))
    }

    @Test fun rejectsOversizedOrDeepResponses() {
        assertThrows(IOException::class.java) { CatalogJson.read("x".repeat(4 * 1024 * 1024 + 1).toResponseBody()) }
        assertThrows(IOException::class.java) { CatalogJson.read(("[".repeat(129) + "]".repeat(129)).toResponseBody()) }
    }
}
