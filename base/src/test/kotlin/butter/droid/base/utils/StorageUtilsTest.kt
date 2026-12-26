// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageUtilsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun keepsSeparateEmptyVolumesAndRemovesDuplicatePaths() {
        val first = folder.newFolder("first")
        val second = folder.newFolder("second")
        val alias = File(first, ".")
        val roots = listOf(null, first, alias, second, File(first, "missing"))
        assertEquals(listOf(first, second), StorageUtils.distinctStorageRoots(roots))
    }
}
