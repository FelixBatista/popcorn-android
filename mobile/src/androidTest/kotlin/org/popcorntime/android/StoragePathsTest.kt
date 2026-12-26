package org.popcorntime.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.torrent.DownloadFileProvider
import butter.droid.base.utils.StorageUtils
import java.io.File
import java.io.FileNotFoundException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoragePathsTest {
    @Test fun cacheAndDownloadsAreWritable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (directory in listOf(StorageUtils.getIdealCacheDirectory(context), StorageUtils.getDownloadDirectory(context))) {
            assertTrue(directory.isDirectory)
            assertTrue(File.createTempFile("storage-test-", ".tmp", directory).delete())
        }
    }
    @Test fun downloadProviderRejectsUnregisteredAndOutsideFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val managed = File.createTempFile("download-test-", ".mp4", StorageUtils.getDownloadDirectory(context))
        val outside = File.createTempFile("outside-test-", ".mp4", context.cacheDir)
        try {
            managed.writeBytes(byteArrayOf(42))
            val uri = DownloadFileProvider.getUri(context, managed)
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.close()
                fail("Unregistered downloads must be rejected")
            } catch (_: FileNotFoundException) { }
            try {
                context.contentResolver.openFileDescriptor(uri, "w")?.close()
                fail("Managed downloads must be read-only")
            } catch (_: FileNotFoundException) { }
            try {
                context.contentResolver.openFileDescriptor(DownloadFileProvider.getUri(context, outside), "r")?.close()
                fail("Files outside managed downloads must be rejected")
            } catch (_: FileNotFoundException) { }
        } finally { managed.delete(); outside.delete() }
    }
}
