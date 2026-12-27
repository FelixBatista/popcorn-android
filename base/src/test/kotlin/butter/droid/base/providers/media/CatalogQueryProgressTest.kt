// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.providers.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogQueryProgressTest {
    @Test fun publishesPartialSuccessAndFinishesAfterBothProviders() {
        val progress = CatalogQueryProgress(2)
        assertEquals(CatalogQueryProgress.Update(finished = false, succeeded = true), progress.complete(1, true))
        assertNull(progress.complete(1, false))
        assertEquals(CatalogQueryProgress.Update(finished = true, succeeded = true), progress.complete(0, false))
        assertNull(progress.complete(0, true))
    }

    @Test fun onlyMarksFailureWhenAllProvidersFail() {
        val progress = CatalogQueryProgress(2)
        assertEquals(CatalogQueryProgress.Update(finished = false, succeeded = false), progress.complete(0, false))
        assertEquals(CatalogQueryProgress.Update(finished = true, succeeded = false), progress.complete(1, false))
    }

    @Test fun singleProviderFinishesImmediately() {
        assertEquals(CatalogQueryProgress.Update(finished = true, succeeded = true),
            CatalogQueryProgress(1).complete(0, true))
    }
}
