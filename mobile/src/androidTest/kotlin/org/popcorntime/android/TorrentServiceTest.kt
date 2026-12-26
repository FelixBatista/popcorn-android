package org.popcorntime.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.torrent.DownloadItem
import butter.droid.base.torrent.TorrentService
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TorrentServiceTest {
    @Test fun persistsAndRemovesPausedQueueItem() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val bound = CountDownLatch(1)
        val service = AtomicReference<TorrentService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service.set((binder as TorrentService.ServiceBinder).getService())
                bound.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        assertTrue(context.bindService(Intent(context, TorrentService::class.java), connection, Context.BIND_AUTO_CREATE))
        val id = "test-${UUID.randomUUID()}"
        try {
            assertTrue(bound.await(15, TimeUnit.SECONDS))
            val item = DownloadItem.fromJson(JSONObject().put("id", id).put("status", DownloadItem.PAUSED)
                .put("title", "Synthetic queue item"))
            instrumentation.runOnMainSync { service.get().enqueueDownload(item) }
            assertNotNull(service.get().getDownload(id))
            assertTrue(File(context.filesDir, "download-queue.json").isFile)
            instrumentation.runOnMainSync { service.get().cancelDownload(id) }
            assertNull(service.get().getDownload(id))
        } finally {
            service.get()?.let { instrumentation.runOnMainSync { it.cancelDownload(id) } }
            context.unbindService(connection)
        }
    }
}
