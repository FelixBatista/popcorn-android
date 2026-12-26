// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class FileUtilsTest {
    @Test fun respectsUnicodeBom() {
        val text = "Olá, legenda"
        val bytes = byteArrayOf(0xff.toByte(), 0xfe.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        assertEquals(text, FileUtils.inputstreamToCharsetString(bytes.inputStream()))
    }

    @Test fun deletesManagedTreeWithoutFollowingLinks() {
        val root = Files.createTempDirectory("plan0-files").toFile()
        try {
            val outside = root.resolve("outside").apply { writeText("keep") }
            val tree = root.resolve("queue").apply { mkdir() }
            tree.resolve("nested").apply { mkdir() }.resolve("video").writeText("data")
            try {
                Files.createSymbolicLink(tree.resolve("link").toPath(), outside.toPath())
            } catch (_: UnsupportedOperationException) {
                // Some file systems do not support symbolic links.
            }
            FileUtils.recursiveDelete(tree)
            assertFalse(tree.exists())
            assertTrue(outside.exists())
        } finally { root.deleteRecursively() }
    }
}
