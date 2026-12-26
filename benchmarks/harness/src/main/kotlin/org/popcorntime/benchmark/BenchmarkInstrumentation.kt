// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.benchmark

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Parcel
import android.os.Parcelable
import android.os.SystemClock
import android.util.Base64
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Kept separate so API 21 can load the harness without the API 24 listener class. */
@android.annotation.TargetApi(24)
private class FrameCollector(
    private val frames: AtomicInteger,
    private val slow: AtomicInteger,
    private val droppedReports: AtomicInteger,
    private val unavailableReports: AtomicInteger,
) {
    private val listener = android.view.Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
        // Android can discard timing reports when the callback cannot keep up. These
        // are missing measurements, not video frames lost by the decoder.
        droppedReports.addAndGet(dropped.coerceAtLeast(0))
        val deadline = if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.DEADLINE) else 16_666_667L
        val duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        if (deadline <= 0 || duration < 0) {
            unavailableReports.incrementAndGet()
        } else {
            frames.incrementAndGet()
            if (duration > deadline) slow.incrementAndGet()
        }
    }
    fun attach(activity: Activity, handler: Handler) = activity.window.addOnFrameMetricsAvailableListener(listener, handler)
    fun detach(activity: Activity) = activity.window.removeOnFrameMetricsAvailableListener(listener)
}

/** Same harness can target the signed baseline or the candidate without changing either APK. */
class BenchmarkInstrumentation : Instrumentation(), Application.ActivityLifecycleCallbacks {
    private var args = Bundle()
    private val current = arrayOfNulls<Activity>(1)
    private var resumed = CountDownLatch(1)
    private val upgradeActivityResumed = CountDownLatch(1)
    private val uiFrames = AtomicInteger()
    private val slowFrames = AtomicInteger()
    private val droppedFrameReports = AtomicInteger()
    private val unavailableFrameReports = AtomicInteger()
    private val frameThread = HandlerThread("benchmark-frames")
    private val firstDraw = AtomicLong()
    private var frameHandler: Handler? = null
    private var frameCollector: FrameCollector? = null
    private lateinit var automation: UiAutomation

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        args = arguments ?: Bundle()
        start()
    }

    override fun onStart() {
        val result = try {
            automation = uiAutomation
            frameThread.start()
            frameHandler = Handler(frameThread.looper)
            if (Build.VERSION.SDK_INT >= 24) frameCollector = FrameCollector(
                uiFrames, slowFrames, droppedFrameReports, unavailableFrameReports)
            (targetContext.applicationContext as Application).registerActivityLifecycleCallbacks(this)
            if (args.getString("scenario") == "stage") {
                val name = requireNotNull(args.getString("name"))
                require(name.matches(Regex("plan1-[A-Za-z0-9._-]+")))
                val directory = if (args.getString("kind") == "complete")
                    File(targetContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Popcorntime")
                else File(targetContext.filesDir, "plan1-benchmark")
                check(directory.isDirectory || directory.mkdirs())
                // Older Android versions can block executeShellCommand before a large
                // stdout pipe is read. Stream the fixture over the temporary adb reverse.
                val url = URL(requireNotNull(args.getString("stageUrl")))
                require(url.protocol == "http" && url.host == "127.0.0.1")
                val connection = url.openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                val partial = File(directory, "$name.part")
                try {
                    val expected = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                    val copied = connection.inputStream.use { input -> partial.outputStream().use { input.copyTo(it) } }
                    check(copied > 0 && (expected < 0 || copied == expected)) { "Incomplete fixture" }
                    check(partial.renameTo(File(directory, name))) { "Cannot publish fixture" }
                } finally {
                    connection.disconnect()
                    partial.delete()
                }
                JSONObject().put("staged", File(directory, name).absolutePath).put("bytes", File(directory, name).length())
            } else if (args.getString("scenario") == "setup") {
                setupPreferences()
                JSONObject().put("setup", true)
            } else if (args.getString("scenario") == "verify") {
                val clazz = targetContext.classLoader.loadClass("butter.droid.base.utils.PrefUtils")
                val preferences = clazz.getMethod("getPrefs", android.content.Context::class.java).invoke(null, targetContext)
                    as android.content.SharedPreferences
                JSONObject().put("sentinelPreserved", preferences.getString("plan1_benchmark_sentinel", null) == "preserve")
            } else if (args.getString("scenario") == "upgrade-seed") {
                seedUpgrade()
            } else if (args.getString("scenario") == "upgrade-verify") {
                verifyUpgrade()
            } else if (args.getString("scenario") == "plan3-upgrade-verify") {
                verifyPlan3Upgrade()
            } else if (args.getString("scenario") == "initial-wait") {
                initialWaitExercise()
            } else if (args.getString("scenario") == "discovery-verify") {
                verifyDiscoveryReflection()
            } else {
                val samples = JSONArray()
                repeat(args.getString("iterations", "1").toInt()) { samples.put(runSample(it)) }
                JSONObject().put("samples", samples)
            }
        } catch (e: Throwable) {
            JSONObject().put("error", e.toString()).put("stack", e.stackTraceToString())
        } finally {
            (targetContext.applicationContext as Application).unregisterActivityLifecycleCallbacks(this)
            frameThread.quitSafely()
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "BENCHMARK_JSON=$result\n") })
    }

    private fun setupPreferences() {
        val clazz = targetContext.classLoader.loadClass("butter.droid.base.utils.PrefUtils")
        val save = clazz.getMethod("save", android.content.Context::class.java, String::class.java, Boolean::class.javaPrimitiveType)
        save.invoke(null, targetContext, "terms_accepted", true)
        save.invoke(null, targetContext, "first_run", false)
        clazz.getMethod("save", android.content.Context::class.java, String::class.java, String::class.java)
            .invoke(null, targetContext, "plan1_benchmark_sentinel", "preserve")
        args.getString("hw")?.toIntOrNull()?.let { hw ->
            clazz.getMethod("save", android.content.Context::class.java, String::class.java, Int::class.javaPrimitiveType)
                .invoke(null, targetContext, "hw_acceleration", hw)
        }
        args.getString("connections")?.toIntOrNull()?.let { limit ->
            require(limit in 1..10000)
            clazz.getMethod("save", android.content.Context::class.java, String::class.java, Int::class.javaPrimitiveType)
                .invoke(null, targetContext, "libtorrent_connectionlimit", limit)
        }
        args.getString("retain")?.toBooleanStrictOrNull()?.let { retain ->
            save.invoke(null, targetContext, "remove_cache", !retain)
        }
        // Instrumentation is force-stopped on finish. Flush asynchronous preference writes first.
        val preferences = clazz.getMethod("getPrefs", android.content.Context::class.java).invoke(null, targetContext)
            as android.content.SharedPreferences
        check(preferences.edit().commit())
    }

    /** Verify the entry points used by Connect SDK after R8 has reduced the app. */
    private fun verifyDiscoveryReflection(): JSONObject {
        val loader = targetContext.classLoader
        val config = Class.forName("com.connectsdk.service.config.ServiceConfig", false, loader)
        val description = Class.forName("com.connectsdk.service.config.ServiceDescription", false, loader)
        val services = listOf("CastService", "RokuService", "DLNAService", "NetcastTVService",
            "WebOSTVService", "AirPlayService", "DIALService", "FireTVService")
        val checked = JSONArray()
        for (name in services) {
            val type = Class.forName("com.connectsdk.service.$name", false, loader)
            check(type.getMethod("discoveryFilter").invoke(null) != null) { "$name has no discovery filter" }
            type.getConstructor(description, config)
            checked.put(name)
        }
        for (name in listOf("ServiceConfig", "AirPlayServiceConfig", "WebOSTVServiceConfig", "NetcastTVServiceConfig")) {
            val type = Class.forName("com.connectsdk.service.config.$name", false, loader)
            type.getConstructor(JSONObject::class.java)
        }
        return JSONObject().put("discoveryVerified", checked)
    }

    /** Give test torrents a title without invoking a catalog or subtitle provider. */
    private fun torrentInfo(source: String): Any {
        val infoClass = targetContext.classLoader.loadClass("butter.droid.base.torrent.StreamInfo")
        val info = infoClass.getConstructor(String::class.java).newInstance(source)
        infoClass.getDeclaredField("title").apply { isAccessible = true }.set(info, "Plan 1 benchmark")
        return info
    }

    /** Exercise the 5 s notice and 30 s retry before the player has been created. */
    private fun initialWaitExercise(): JSONObject {
        fun seed(paused: Boolean) {
            val connection = URL("http://127.0.0.1:49300/control?paused=${if (paused) 1 else 0}").openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            try { check(connection.responseCode == 200) } finally { connection.disconnect() }
        }
        fun node(vararg labels: String): AccessibilityNodeInfo? {
            val root = automation.rootInActiveWindow ?: return null
            return labels.asSequence().flatMap { root.findAccessibilityNodeInfosByText(it).asSequence() }
                .firstOrNull { it.isVisibleToUser }
        }
        fun awaitNode(timeout: Long, vararg labels: String): AccessibilityNodeInfo? {
            val end = SystemClock.elapsedRealtime() + timeout
            while (SystemClock.elapsedRealtime() < end) {
                node(*labels)?.let { return it }
                SystemClock.sleep(250)
            }
            return null
        }
        val source = requireNotNull(args.getString("source"))
        val info = torrentInfo(source)
        val tv = targetContext.packageName.contains(".tv.")
        val activityClass = if (tv) "butter.droid.tv.activities.TVStreamLoadingActivity"
            else "butter.droid.activities.StreamLoadingActivity"
        val intent = Intent().setClassName(targetContext.packageName, activityClass)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(if (tv) "stream_info" else "mInfo", info as android.os.Parcelable)
        resumed = CountDownLatch(1)
        seed(true)
        try {
            runOnMainSync { current[0] = null; targetContext.startActivity(intent) }
            val notice = awaitNode(15000, "Waiting for stream data", "Aguardando dados") != null
            val retry = awaitNode(35000, "Try again", "Tentar novamente")
            seed(false)
            val clicked = retry?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            val opened = resumed.await(60000, TimeUnit.MILLISECONDS)
            var frame = false
            val deadline = SystemClock.elapsedRealtime() + 20000
            while (opened && !frame && SystemClock.elapsedRealtime() < deadline) {
                runOnMainSync { frame = snapshot(current[0]).optBoolean("firstFrame", false) }
                if (!frame) SystemClock.sleep(100)
            }
            return JSONObject().put("noticeShown", notice).put("retryClicked", clicked)
                .put("playerOpened", opened).put("firstFrame", frame)
        } finally {
            seed(false)
            runOnMainSync { current[0]?.finish() }
        }
    }

    /** Run only on a dedicated test emulator after staging the fixture on the baseline. */
    private fun seedUpgrade(): JSONObject {
        setupPreferences()
        val fixture = File(targetContext.filesDir, "plan1-benchmark/plan1-h264.mp4")
        check(fixture.isFile) { "Stage the fixture before seeding an upgrade" }
        val root = File(targetContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: targetContext.filesDir, "Popcorntime/queue-plan1-upgrade")
        check(root.isDirectory || root.mkdirs())
        val video = File(root, "plan1-upgrade.mp4")
        fixture.copyTo(video, overwrite = true)
        val location = android.net.Uri.fromFile(video).toString()
        val loader = targetContext.classLoader
        val mediaClass = loader.loadClass("butter.droid.base.providers.media.models.Media")
        val movie = loader.loadClass("butter.droid.base.providers.media.models.Movie").getConstructor().newInstance()
        mediaClass.getField("videoId").set(movie, "plan1-upgrade")
        mediaClass.getField("title").set(movie, "Plan 1 upgrade fixture")
        val infoClass = loader.loadClass("butter.droid.base.torrent.StreamInfo")
        val info = infoClass.getConstructor(mediaClass, String::class.java, String::class.java, String::class.java)
            .newInstance(movie, null, null, null)
        infoClass.getMethod("setVideoLocation", String::class.java).invoke(info, location)
        seedLegacyPosition(info as Parcelable, location)
        val queueFile = File(targetContext.filesDir, "download-queue.json")
        val queue = if (queueFile.isFile) JSONArray(queueFile.readText()) else JSONArray()
        check((0 until queue.length()).none { queue.optJSONObject(it)?.optString("id") == "plan1-upgrade" }) {
            "Upgrade fixture already exists"
        }
        queue.put(JSONObject().put("id", "plan1-upgrade").put("title", "Plan 1 upgrade fixture")
            .put("videoId", "plan1-upgrade").put("torrentUrl", "").put("torrentFile", "")
            .put("status", "completed").put("storageDirectory", root.absolutePath)
            .put("filePath", video.absolutePath).put("sizeBytes", video.length()).put("progress", 100))
        queueFile.writeText(queue.toString())
        File(targetContext.filesDir, "plan1-upgrade-marker.json").writeText(JSONObject()
            .put("location", location).put("path", video.absolutePath).put("sha256", digest(video)).toString())
        return verifyUpgrade()
    }

    private fun legacyPositionKey(location: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest("location:$location".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return "position_$hash"
    }

    /** Match the reference app's legacy resume preferences without calling its obfuscated store. */
    private fun seedLegacyPosition(info: Parcelable, location: String) {
        val parcel = Parcel.obtain()
        val encoded = try {
            info.writeToParcel(parcel, 0)
            Base64.encodeToString(parcel.marshall(), Base64.NO_WRAP)
        } finally {
            parcel.recycle()
        }
        val history = targetContext.getSharedPreferences("playback_resume_positions", 0)
        val key = legacyPositionKey(location)
        val existing = JSONArray(history.getString("recent_entries", "[]") ?: "[]")
        val recents = JSONArray().put(JSONObject().put("key", key).put("position", 123456L)
            .put("updated", System.currentTimeMillis()).put("info", encoded))
        for (index in 0 until existing.length()) {
            if (recents.length() >= 50) break
            val entry = existing.optJSONObject(index) ?: continue
            if (entry.optString("key") != key) recents.put(entry)
        }
        check(history.edit().putLong(key, 123456L).putString("recent_entries", recents.toString()).commit())
    }

    private fun validLegacyInfo(encoded: String, location: String): Boolean = runCatching {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val parcel = Parcel.obtain()
        try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            val type = targetContext.classLoader.loadClass("butter.droid.base.torrent.StreamInfo")
            val creator = type.getField("CREATOR").get(null) as Parcelable.Creator<*>
            val info = creator.createFromParcel(parcel)
            type.getMethod("getVideoLocation").invoke(info) == location
        } finally {
            parcel.recycle()
        }
    }.getOrDefault(false)

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun verifyUpgrade(): JSONObject {
        val marker = JSONObject(File(targetContext.filesDir, "plan1-upgrade-marker.json").readText())
        val location = marker.getString("location")
        val key = legacyPositionKey(location)
        val history = targetContext.getSharedPreferences("playback_resume_positions", 0)
        val queue = JSONArray(File(targetContext.filesDir, "download-queue.json").readText())
        val item = (0 until queue.length()).mapNotNull { queue.optJSONObject(it) }
            .firstOrNull { it.optString("id") == "plan1-upgrade" }
        val video = File(marker.getString("path"))
        val prefs = targetContext.classLoader.loadClass("butter.droid.base.utils.PrefUtils")
            .getMethod("getPrefs", android.content.Context::class.java).invoke(null, targetContext)
            as android.content.SharedPreferences
        return JSONObject().put("sentinelPreserved", prefs.getString("plan1_benchmark_sentinel", null) == "preserve")
            .put("positionPreserved", history.getLong(key, 0) == 123456L)
            .put("recentHistoryPreserved", JSONArray(history.getString("recent_entries", "[]"))
                .let { entries -> (0 until entries.length()).any { index ->
                    val entry = entries.optJSONObject(index)
                    entry?.optString("key") == key && entry.optLong("position") == 123456L &&
                        validLegacyInfo(entry.optString("info"), location)
                } })
            .put("queuePreserved", item?.optString("status") == "completed" && item.optString("filePath") == video.absolutePath)
            .put("downloadPreserved", video.isFile && digest(video) == marker.getString("sha256"))
    }

    /** Open the manifest-declared library screen so offline startup also triggers migration. */
    private fun verifyPlan3Upgrade(): JSONObject {
        val marker = JSONObject(File(targetContext.filesDir, "plan1-upgrade-marker.json").readText())
        val location = marker.getString("location")
        // This is the manifest component name, not a reflected app class.
        val launch = Intent().setClassName(targetContext.packageName, "butter.droid.base.library.LibraryActivity")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        runOnMainSync { targetContext.startActivity(launch) }
        val activityResumed = upgradeActivityResumed.await(20, TimeUnit.SECONDS)

        // Opening the database read-only cannot trigger the app's migration.
        val file = targetContext.getDatabasePath("streaming-library.db")
        val deadline = SystemClock.elapsedRealtime() + 30_000
        var migrated = false
        var position = false
        var continuing = false
        var readError: String? = null
        while (SystemClock.elapsedRealtime() < deadline && !migrated) {
            if (file.isFile) {
                runCatching {
                    SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                        val complete = db.rawQuery("SELECT 1 FROM migrations WHERE id=?", arrayOf("legacy-recents"))
                            .use { it.moveToFirst() }
                        if (complete) {
                            db.rawQuery("SELECT key_json, position, continuing FROM entries WHERE profile=? AND deleted=0",
                                arrayOf("default")).use { rows ->
                                while (rows.moveToNext()) {
                                    val key = runCatching { JSONObject(rows.getString(0)) }.getOrNull() ?: continue
                                    if (key.optString("provider") == "local" && key.optString("kind") == "LOCAL" &&
                                        key.optString("title") == location) {
                                        position = rows.getLong(1) == 123456L
                                        continuing = rows.getInt(2) == 1
                                        break
                                    }
                                }
                            }
                        }
                        complete
                    }
                }.onSuccess {
                    migrated = it
                    readError = null
                }
                    .onFailure { readError = it.toString() }
            }
            if (!migrated) SystemClock.sleep(200)
        }

        val result = verifyUpgrade()
        result.put("legacyPositionPreserved", result.getBoolean("positionPreserved"))
        result.put("activityResumed", activityResumed)
        result.put("libraryDatabasePresent", file.isFile)
        result.put("libraryMigrationCompleted", migrated)
        result.put("positionPreserved", position)
        result.put("continueWatchingPreserved", continuing)
        readError?.let { result.put("libraryReadError", it) }
        return result
    }

    /** Clear only the staged benchmark file's checkpoint in the Plan 3 store. */
    private fun resetPlan3Fixture(location: String) {
        val file = targetContext.getDatabasePath("streaming-library.db")
        if (!file.isFile) return
        val profile = targetContext.getSharedPreferences("streaming-library", 0).getString("active", "default") ?: "default"
        val id = listOf("local", "LOCAL", location, "", "").joinToString("") { "${it.length}:$it" }
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.beginTransaction()
            try {
                db.delete("members", "profile=? AND id=?", arrayOf(profile, id))
                db.delete("entries", "profile=? AND id=?", arrayOf(profile, id))
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
    }

    private fun runSample(index: Int): JSONObject {
        val scenario = args.getString("scenario", "local")
        val tv = targetContext.packageName.contains(".tv.")
        val rawSource = requireNotNull(args.getString("source")) { "Missing source" }
        val source = if (rawSource.startsWith("local:")) {
            val name = rawSource.removePrefix("local:")
            require(name.matches(Regex("plan1-[A-Za-z0-9._-]+")))
            android.net.Uri.fromFile(File(targetContext.filesDir, "plan1-benchmark/$name")).toString()
        } else rawSource
        val loader = targetContext.classLoader
        val infoClass = loader.loadClass("butter.droid.base.torrent.StreamInfo")
        val local = scenario == "local"
        // Every measured launch starts at zero. The test owns this fixture's
        // position, and must preserve all unrelated playback history.
        val identity = if (local) "location:$source" else "torrent:$source|"
        val positionKey = "position_" + MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        check(targetContext.getSharedPreferences("playback_resume_positions", 0).edit().remove(positionKey).commit())
        if (local) resetPlan3Fixture(source)
        val info = if (local) infoClass.getMethod("forVideo", loader.loadClass("butter.droid.base.providers.media.models.Media"), String::class.java)
            .invoke(null, null, source) else torrentInfo(source)
        val activityClass = when {
            local && tv -> "butter.droid.tv.activities.TVVideoPlayerActivity"
            local -> "butter.droid.activities.VideoPlayerActivity"
            tv -> "butter.droid.tv.activities.TVStreamLoadingActivity"
            else -> "butter.droid.activities.StreamLoadingActivity"
        }
        val intent = Intent().setClassName(targetContext.packageName, activityClass)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (local && !tv) intent.action = Intent.ACTION_VIEW.also { intent.data = android.net.Uri.parse(source) }
        else intent.putExtra(if (tv) "stream_info" else "mInfo", info as android.os.Parcelable)
        val started = SystemClock.elapsedRealtimeNanos()
        resumed = CountDownLatch(1)
        firstDraw.set(0)
        uiFrames.set(0)
        slowFrames.set(0)
        droppedFrameReports.set(0)
        unavailableFrameReports.set(0)
        runOnMainSync { current[0] = null; targetContext.startActivity(intent) }
        check(resumed.await(args.getString("loadingTimeoutMs", "60000").toLong(), TimeUnit.MILLISECONDS)) { "Player did not resume" }
        var firstFrame = 0L
        var snapshot = JSONObject()
        val deadline = SystemClock.elapsedRealtime() + args.getString("frameTimeoutMs", "20000").toLong()
        while (SystemClock.elapsedRealtime() < deadline) {
            runOnMainSync { snapshot = snapshot(current[0]) }
            if (snapshot.optInt("displayedFrames", 0) > 0 || snapshot.optBoolean("firstFrame", false)) {
                firstFrame = SystemClock.elapsedRealtimeNanos(); break
            }
            SystemClock.sleep(100)
        }
        if (firstFrame == 0L) {
            runOnMainSync { current[0]?.finish() }
            return JSONObject().put("index", index).put("scenario", scenario).put("firstFrameMs", JSONObject.NULL)
                .put("snapshot", snapshot).put("error", "No first frame before timeout").put("actions", JSONArray())
        }
        val firstFrameCounters = frameCounters(snapshot)
        val firstFramePosition = snapshot.optLong("positionMs", -1)
        // Progress is published asynchronously. Wait for its first measurement
        // so an active-transfer test cannot silently use a full file.
        if (!local) {
            val progressDeadline = SystemClock.elapsedRealtime() + 3000
            while (snapshot.optLong("fileSize", 0) <= 0 && SystemClock.elapsedRealtime() < progressDeadline) {
                SystemClock.sleep(100)
                runOnMainSync { snapshot = snapshot(current[0]) }
            }
        }
        val sourceSizeAtStart = snapshot.optLong("fileSize", 0)
        val verifiedAtStart = snapshot.optLong("downloadBytes", -1)
        uiFrames.set(0)
        slowFrames.set(0)
        droppedFrameReports.set(0)
        unavailableFrameReports.set(0)
        val hasTrace = snapshot.has("events")
        val actions = JSONArray()
        var lastCommand = -1.0
        repeat(if (index == 0) args.getString("actions", "0").toInt() else 0) { n ->
            val desiredPlaying = n % 2 != 0
            val hiddenCenter = tv && n == 0 && args.getString("hiddenFirst") == "true"
            if (hiddenCenter) runOnMainSync {
                val activity = current[0] ?: return@runOnMainSync
                val manager = activity.javaClass.getMethod("getSupportFragmentManager").invoke(activity)
                val fragments = manager.javaClass.getMethod("getFragments").invoke(manager) as List<*>
                val overlay = fragments.firstOrNull { it?.javaClass?.simpleName == "TVPlaybackOverlayFragment" }
                overlay?.javaClass?.getMethod("hideControlsOverlay", Boolean::class.javaPrimitiveType)?.invoke(overlay, false)
            }
            val lookupStarted = SystemClock.elapsedRealtimeNanos()
            val target = if (tv) null else transportTarget()
            val sent = SystemClock.elapsedRealtimeNanos()
            sendTransport(tv, hiddenCenter, desiredPlaying, target)
            val injectionMs = (SystemClock.elapsedRealtimeNanos() - sent) / 1e6
            // Trace marks already carry the input and draw timestamps. Avoid repeatedly
            // serializing the entire trace on the main thread while a frame is drawn.
            if (hasTrace) SystemClock.sleep(250)
            var visual = 0L
            var confirmed = 0L
            var traceVisual: Double? = null
            var traceConfirmed: Double? = null
            var command: Double? = null
            val until = SystemClock.elapsedRealtime() + 4000
            while (SystemClock.elapsedRealtime() < until) {
                runOnMainSync {
                    val activity = current[0]
                    snapshot = if (hasTrace) traceSnapshot(activity) else snapshot(activity)
                    val button = activity?.findViewById<View>(activity.resources.getIdentifier("play_button", "id", targetContext.packageName))
                    if (visual == 0L && !tv && button?.isShown == true &&
                        button.contentDescription?.toString()?.contains(if (desiredPlaying) "Pause" else "Play", true) == true) {
                        activity?.window?.decorView?.postOnAnimation { if (visual == 0L) visual = SystemClock.elapsedRealtimeNanos() }
                    }
                }
                val events = snapshot.optJSONArray("events")
                if (events != null) {
                    val origin = snapshot.optDouble("traceOriginElapsedMs", 0.0)
                    for (i in 0 until events.length()) {
                        val event = events.optJSONObject(i) ?: continue
                        val time = event.optDouble("elapsedMs", -1.0)
                        val name = event.optString("event")
                        if (name == (if (desiredPlaying) "command_play" else "command_pause")) {
                            if (time > lastCommand && origin + time >= sent / 1e6 &&
                                (command == null || time < command!!)) command = time
                        } else if (command != null && time >= command!!) {
                            val latency = (origin + time - sent / 1e6).coerceAtLeast(0.0)
                            if (name == (if (desiredPlaying) "state_displayed_play" else "state_displayed_pause")) traceVisual = latency
                            if (name == (if (desiredPlaying) "engine_playing" else "engine_paused")) traceConfirmed = latency
                        }
                    }
                } else if (snapshot.optBoolean("playing") == desiredPlaying && confirmed == 0L) {
                    confirmed = SystemClock.elapsedRealtimeNanos()
                }
                if ((traceVisual != null || (events == null && (visual > 0 || tv))) &&
                    (traceConfirmed != null || confirmed > 0)) break
                SystemClock.sleep(if (hasTrace) 250 else 75)
            }
            if (command != null) lastCommand = command!!
            actions.put(JSONObject().put("visualMs", traceVisual ?: if (snapshot.optJSONArray("events") == null && visual > 0) (visual - sent) / 1e6 else JSONObject.NULL)
                .put("confirmedMs", traceConfirmed ?: if (confirmed > 0) (confirmed - sent) / 1e6 else JSONObject.NULL)
                .put("targetLookupMs", (sent - lookupStarted) / 1e6).put("injectionMs", injectionMs))
        }
        // Keep interaction frame metrics separate from steady playback metrics.
        val actionFrames = if (actions.length() > 0) uiFrames.get() else 0
        val actionSlowFrames = if (actions.length() > 0) slowFrames.get() else 0
        val actionDroppedReports = if (actions.length() > 0) droppedFrameReports.get() else 0
        val actionUnavailableReports = if (actions.length() > 0) unavailableFrameReports.get() else 0
        var afterActionsCounters = firstFrameCounters
        if (actions.length() > 0) {
            runOnMainSync { snapshot = snapshot(current[0]) }
            afterActionsCounters = frameCounters(snapshot)
        }
        val recoveryExercise = args.getString("exercise")
        val recovery = if (index == 0 && recoveryExercise in setOf("recovery", "retry"))
            exerciseRecovery(recoveryExercise == "retry") else null
        val networkResume = if (index == 0 && recoveryExercise == "network-resume") exerciseNetworkResume() else null
        val focus = if (index == 0 && args.getString("exercise") == "focus") exerciseFocus() else null
        val recreation = if (index == 0 && args.getString("exercise") == "recreate") exerciseRecreation() else null
        val serviceRebind = if (index == 0 && args.getString("exercise") == "service-rebind") exerciseServiceRebind() else null
        SystemClock.sleep(args.getString("warmupMs", "3000").toLong().coerceAtLeast(0))
        var stableStart = JSONObject()
        runOnMainSync { stableStart = snapshot(current[0]) }
        val stableCounters = frameCounters(stableStart)
        val duration = args.getString("durationMs", "1000").toLong()
        val awaitComplete = args.getString("awaitCompleteMs", "0").toLong()
        val stop = SystemClock.elapsedRealtime() + maxOf(duration, awaitComplete)
        val minimumStop = SystemClock.elapsedRealtime() + duration
        var lastPosition = stableStart.optLong("positionMs", -1)
        var lastAdvance = SystemClock.elapsedRealtime()
        var interruption: String? = null
        while (SystemClock.elapsedRealtime() < stop) {
            runOnMainSync { snapshot = snapshot(current[0]) }
            if (duration >= 60000) {
                val position = snapshot.optLong("positionMs", -1)
                if (position < 0 || snapshot.optString("phase") == "ERROR") {
                    interruption = "Player stopped or reported an error"
                    break
                }
                if (position > lastPosition) {
                    lastPosition = position
                    lastAdvance = SystemClock.elapsedRealtime()
                } else if (SystemClock.elapsedRealtime() - lastAdvance > 30000) {
                    interruption = "Playback position did not advance for 30 seconds"
                    break
                }
            }
            if (awaitComplete > 0 && SystemClock.elapsedRealtime() >= minimumStop && snapshot.optLong("fileSize") > 0 &&
                snapshot.optLong("downloadBytes") >= snapshot.optLong("fileSize")) break
            SystemClock.sleep(if (duration >= 60000) 5000 else 250)
        }
        runOnMainSync { snapshot = snapshot(current[0]) }
        val endCounters = frameCounters(snapshot)
        val events = snapshot.optJSONArray("events")
        fun eventTime(name: String): Double? {
            if (events == null) return null
            for (i in 0 until events.length()) {
                val event = events.optJSONObject(i) ?: continue
                if (event.optString("event") == name) return event.optDouble("elapsedMs")
            }
            return null
        }
        val dataReady = eventTime("initial_data_ready")
        val frameReady = eventTime("first_frame")
        val result = JSONObject().put("index", index).put("scenario", scenario)
            .put("firstFrameMs", if (firstFrame > 0) (firstFrame - started) / 1e6 else JSONObject.NULL)
            .put("firstFramePositionMs", if (firstFramePosition >= 0) firstFramePosition else JSONObject.NULL)
            .put("sourceSizeAtStart", if (sourceSizeAtStart > 0) sourceSizeAtStart else JSONObject.NULL)
            .put("verifiedAtStart", if (verifiedAtStart >= 0) verifiedAtStart else JSONObject.NULL)
            .put("dataToFrameMs", if (dataReady != null && frameReady != null) frameReady - dataReady else JSONObject.NULL)
            .put("firstDrawMs", if (firstDraw.get() > 0) (firstDraw.get() - started) / 1e6 else JSONObject.NULL)
            .put("uiFrames", actionFrames).put("slowUiFrames", actionSlowFrames)
            .put("uiMetricReportsDropped", actionDroppedReports)
            .put("uiMetricReportsUnavailable", actionUnavailableReports)
            .put("frameCounters", JSONObject().put("firstFrame", firstFrameCounters)
                .put("afterActions", afterActionsCounters).put("stableStart", stableCounters)
                .put("end", endCounters))
            .put("snapshot", snapshot).put("actions", actions)
        for ((key, output) in mapOf("displayedFrames" to "stableDisplayedFrames", "lostFrames" to "stableLostFrames")) {
            if (duration > 0 && stableStart.has(key) && snapshot.has(key)) {
                val delta = snapshot.optLong(key) - stableStart.optLong(key)
                if (delta >= 0) result.put(output, delta)
            }
        }
        if (recovery != null) result.put(if (recoveryExercise == "retry") "retry" else "recovery", recovery)
        if (networkResume != null) result.put("networkResume", networkResume)
        if (focus != null) result.put("focus", focus)
        if (recreation != null) result.put("recreation", recreation)
        if (serviceRebind != null) result.put("serviceRebind", serviceRebind)
        if (interruption != null) result.put("longInterruption", interruption)
        val memoryReopen = args.getString("memoryReopen") == "true"
        if (memoryReopen) result.put("memoryDuring", memorySnapshot())
        runOnMainSync { current[0]?.finish() }
        if (memoryReopen) {
            val closeDeadline = SystemClock.elapsedRealtime() + 15000
            while (current[0] != null && SystemClock.elapsedRealtime() < closeDeadline) SystemClock.sleep(100)
            // Give the player and torrent service time to release their resources.
            SystemClock.sleep(5000)
            result.put("memoryAfterClose", memorySnapshot().put("playerClosed", current[0] == null))
        } else SystemClock.sleep(700)
        return result
    }

    /** Reproduce a service connection arriving after the player view exists. */
    private fun exerciseServiceRebind(): JSONObject {
        var state = JSONObject()
        val deadline = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < deadline) {
            runOnMainSync { state = snapshot(current[0]) }
            if (state.optBoolean("torrentServiceBound")) break
            SystemClock.sleep(100)
        }
        val result = JSONObject().put("initiallyBound", state.optBoolean("torrentServiceBound"))
        if (!state.optBoolean("torrentServiceBound")) return result
        runOnMainSync {
            val activity = checkNotNull(current[0])
            val manager = activity.javaClass.getMethod("getSupportFragmentManager").invoke(activity)
            val fragments = manager.javaClass.getMethod("getFragments").invoke(manager) as List<*>
            val fragment = checkNotNull(fragments.firstOrNull { it?.javaClass?.simpleName?.endsWith("VideoPlayerFragment") == true })
            val bind = fragment.javaClass.methods.first { it.name == "bindTorrentService" }
            bind.invoke(fragment, null as Any?)
            result.put("detached", !snapshot(activity).optBoolean("torrentServiceBound", true))
            activity.javaClass.getMethod("onTorrentServiceConnected").invoke(activity)
            state = snapshot(activity)
            result.put("reconnected", state.optBoolean("torrentServiceBound"))
        }
        val position = state.optLong("positionMs", -1)
        val advanceDeadline = SystemClock.elapsedRealtime() + 10000
        while (SystemClock.elapsedRealtime() < advanceDeadline) {
            SystemClock.sleep(250)
            runOnMainSync { state = snapshot(current[0]) }
            if (state.optLong("positionMs", -1) > position + 1000) break
        }
        return result.put("positionAdvanced", state.optLong("positionMs", -1) > position + 1000)
    }

    @Suppress("DEPRECATION")
    private fun memorySnapshot(): JSONObject {
        val info = android.os.Debug.MemoryInfo()
        android.os.Debug.getMemoryInfo(info)
        return JSONObject().put("pid", android.os.Process.myPid()).put("pssKiB", info.totalPss)
            .put("nativeAllocatedBytes", android.os.Debug.getNativeHeapAllocatedSize())
    }

    private fun playerCommand(name: String, position: Long? = null) {
        runOnMainSync {
            val activity = checkNotNull(current[0])
            val manager = activity.javaClass.getMethod("getSupportFragmentManager").invoke(activity)
            val fragments = manager.javaClass.getMethod("getFragments").invoke(manager) as List<*>
            val fragment = checkNotNull(fragments.firstOrNull { it?.javaClass?.simpleName?.endsWith("VideoPlayerFragment") == true })
            if (position == null) fragment.javaClass.getMethod(name).invoke(fragment)
            else fragment.javaClass.getMethod(name, Long::class.javaPrimitiveType).invoke(fragment, position)
        }
    }

    /** Recreate the actual activity while paused and verify its transport state. */
    private fun exerciseRecreation(): JSONObject {
        fun read(): JSONObject {
            var value = JSONObject()
            runOnMainSync { value = snapshot(current[0]) }
            return value
        }
        fun await(predicate: (JSONObject) -> Boolean): JSONObject {
            val deadline = SystemClock.elapsedRealtime() + 15000
            var value = read()
            while (!predicate(value) && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(100)
                value = read()
            }
            return value
        }
        val duration = read().optLong("durationMs")
        check(duration > 10000) { "Recreation requires a seekable fixture" }
        val target = duration / 3
        playerCommand("seekTo", target)
        playerCommand("pause")
        val paused = await { !it.optBoolean("wantsPlayback", true) && kotlin.math.abs(it.optLong("positionMs") - target) < 3000 }
        var old: Activity? = null
        runOnMainSync { old = current[0]; old?.recreate() }
        val deadline = SystemClock.elapsedRealtime() + 15000
        var replaced = false
        while (!replaced && SystemClock.elapsedRealtime() < deadline) {
            runOnMainSync { replaced = current[0] != null && current[0] !== old }
            if (!replaced) SystemClock.sleep(100)
        }
        val restored = await { !it.optBoolean("wantsPlayback", true) && kotlin.math.abs(it.optLong("positionMs") - target) < 3000 }
        val pausedAfter = replaced && !restored.optBoolean("wantsPlayback", true) && !restored.optBoolean("playing")
        if (replaced) playerCommand("play")
        val resumed = if (replaced) await { it.optBoolean("playing") && it.optLong("positionMs") > target + 250 } else JSONObject()
        return JSONObject().put("targetMs", target).put("pausedBefore", !paused.optBoolean("wantsPlayback", true))
            .put("activityRecreated", replaced).put("pausedAfter", pausedAfter)
            .put("positionRestored", replaced && kotlin.math.abs(restored.optLong("positionMs") - target) < 3000)
            .put("resumed", resumed.optBoolean("playing") && resumed.optLong("positionMs") > target + 250)
    }

    @Suppress("DEPRECATION")
    private fun exerciseFocus(): JSONObject {
        val manager = targetContext.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
        val listener = AudioManager.OnAudioFocusChangeListener { }
        fun waitFor(predicate: (JSONObject) -> Boolean): Boolean {
            val deadline = SystemClock.elapsedRealtime() + 10000
            while (SystemClock.elapsedRealtime() < deadline) {
                var state = JSONObject()
                runOnMainSync { state = snapshot(current[0]) }
                if (predicate(state)) return true
                SystemClock.sleep(100)
            }
            return false
        }
        val granted = manager.requestAudioFocus(listener, AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!granted) return JSONObject().put("granted", false)
        val paused = try { waitFor { !it.optBoolean("wantsPlayback", true) } }
            finally { manager.abandonAudioFocus(listener) }
        val resumed = waitFor { it.optBoolean("playing") && it.optBoolean("wantsPlayback") }
        return JSONObject().put("granted", true).put("paused", paused).put("resumed", resumed)
    }

    /** Verify passive recovery after a network interruption longer than the HTTP timeout. */
    private fun exerciseNetworkResume(): JSONObject {
        fun seed(paused: Boolean): JSONObject {
            val connection = URL("http://127.0.0.1:49300/control?paused=${if (paused) 1 else 0}").openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            return try {
                check(connection.responseCode == 200)
                JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            } finally { connection.disconnect() }
        }
        fun read(): JSONObject {
            var value = JSONObject()
            runOnMainSync { value = snapshot(current[0]) }
            return value
        }
        val initial = read()
        val initialPosition = initial.optLong("positionMs", -1)
        var pausedSeed = JSONObject()
        var restoredSeed = JSONObject()
        var waitingPosition = -1L
        try {
            pausedSeed = seed(true)
            val deadline = SystemClock.elapsedRealtime() + 90000
            var last = initialPosition
            var lastAdvance = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(500)
                val state = read()
                val position = state.optLong("positionMs", -1)
                if (position > last) { last = position; lastAdvance = SystemClock.elapsedRealtime() }
                if (position >= 0 && SystemClock.elapsedRealtime() - lastAdvance >= 6000 &&
                    state.optString("phase") == "BUFFERING") {
                    waitingPosition = position
                    break
                }
            }
            if (waitingPosition >= 0) SystemClock.sleep(35000)
        } finally { restoredSeed = seed(false) }
        val restoredAt = SystemClock.elapsedRealtime()
        var resumed = read()
        while (SystemClock.elapsedRealtime() - restoredAt < 120000 &&
            !(resumed.optBoolean("playing") && resumed.optLong("positionMs", -1) >= waitingPosition + 1000)) {
            SystemClock.sleep(500)
            resumed = read()
        }
        return JSONObject().put("waitingObserved", waitingPosition >= 0)
            .put("intentPreserved", resumed.optBoolean("wantsPlayback"))
            .put("resumedWithoutCommand", waitingPosition >= 0 && resumed.optBoolean("playing") &&
                resumed.optLong("positionMs", -1) >= waitingPosition + 1000)
            .put("waitingPositionMs", waitingPosition).put("finalPositionMs", resumed.optLong("positionMs", -1))
            .put("finalPhase", resumed.optString("phase")).put("resumeElapsedMs", SystemClock.elapsedRealtime() - restoredAt)
            .put("pausedSeedTorrents", pausedSeed.optInt("pausedTorrents", -1))
            .put("resumedSeedTorrents", restoredSeed.optInt("pausedTorrents", -1))
    }

    /** Stops the private seeder, seeks beyond the buffer, pauses, restores it, and resumes. */
    private fun exerciseRecovery(clickRetry: Boolean): JSONObject {
        fun seed(paused: Boolean): JSONObject {
            val connection = URL("http://127.0.0.1:49300/control?paused=${if (paused) 1 else 0}").openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            return try {
                check(connection.responseCode == 200)
                JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            } finally { connection.disconnect() }
        }
        fun read(): JSONObject {
            var value = JSONObject()
            runOnMainSync { value = snapshot(current[0]) }
            return value
        }
        fun waitFor(timeout: Long, predicate: (JSONObject) -> Boolean): JSONObject {
            val end = SystemClock.elapsedRealtime() + timeout
            var value = read()
            while (!predicate(value) && SystemClock.elapsedRealtime() < end) {
                SystemClock.sleep(250)
                value = read()
            }
            return value
        }
        val initial = read()
        val duration = initial.optLong("durationMs")
        check(duration > 10000) { "Recovery requires a seekable video longer than ten seconds" }
        val target = duration * 8 / 10
        var waiting: JSONObject
        var paused: JSONObject
        var stoppedSeed = JSONObject()
        var restoredSeed = JSONObject()
        try {
            stoppedSeed = seed(true)
            playerCommand("seekTo", target)
            waiting = waitFor(5000) { it.optString("phase") in setOf("BUFFERING", "SEEKING") }
            playerCommand("pause")
            paused = waitFor(5000) { !it.optBoolean("wantsPlayback", true) }
        } finally { restoredSeed = seed(false) }
        SystemClock.sleep(2000)
        val afterNetwork = read()
        val pausePreserved = !afterNetwork.optBoolean("wantsPlayback", true) && !afterNetwork.optBoolean("playing")
        val resumeStarted = SystemClock.elapsedRealtime()
        playerCommand("play")
        var retryOffered = false
        var retryClicked = false
        var nextRetryCheck = resumeStarted + 32000
        // A disconnected peer can be subject to libtorrent's 60 s reconnect interval.
        val resumed = waitFor(100000) {
            val now = SystemClock.elapsedRealtime()
            if (!retryOffered && now >= nextRetryCheck) {
                val root = automation.rootInActiveWindow
                val button = listOf("Try again", "Tentar novamente").asSequence().flatMap { label ->
                    root?.findAccessibilityNodeInfosByText(label).orEmpty().asSequence()
                }.firstOrNull { node -> node.isVisibleToUser }
                retryOffered = button != null
                if (clickRetry && button != null) {
                    retryClicked = button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                nextRetryCheck = now + 2000
            }
            it.optBoolean("playing") && it.optLong("positionMs") >= target + 250
        }
        return JSONObject().put("seekTargetMs", target).put("waitingObserved", waiting.optString("phase") in setOf("BUFFERING", "SEEKING"))
            .put("pauseConfirmed", !paused.optBoolean("wantsPlayback", true)).put("pausePreservedAfterNetwork", pausePreserved)
            .put("resumedAtTarget", resumed.optBoolean("playing") && resumed.optLong("positionMs") >= target + 250)
            .put("finalPositionMs", resumed.optLong("positionMs"))
            .put("resumeElapsedMs", SystemClock.elapsedRealtime() - resumeStarted)
            .put("retryOfferedDuringWait", retryOffered)
            .put("retryClicked", retryClicked)
            .put("finalPhase", resumed.optString("phase")).put("finalPlaying", resumed.optBoolean("playing"))
            .put("finalVerifiedBytes", resumed.optLong("downloadBytes")).put("finalReadableBytes", resumed.optLong("readableBytes"))
            .put("pausedSeedTorrents", stoppedSeed.optInt("pausedTorrents", -1))
            .put("resumedSeedTorrents", restoredSeed.optInt("pausedTorrents", -1))
    }

    private fun transportTarget(): Rect {
        val rect = Rect()
        runOnMainSync {
            val activity = current[0] ?: return@runOnMainSync
            val button = activity.findViewById<View>(activity.resources.getIdentifier("play_button", "id", targetContext.packageName))
            if (button != null && button.isShown) button.getGlobalVisibleRect(rect)
            else activity.window.decorView.getGlobalVisibleRect(rect)
        }
        check(!rect.isEmpty) { "Transport target unavailable" }
        return rect
    }

    private fun sendTransport(tv: Boolean, center: Boolean = false, play: Boolean, target: Rect?) {
        if (tv) {
            val now = SystemClock.uptimeMillis()
            val key = if (center) KeyEvent.KEYCODE_DPAD_CENTER else if (play) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE
            automation.injectInputEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0), false)
            SystemClock.sleep(10)
            automation.injectInputEvent(KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, key, 0), false)
        } else {
            val rect = requireNotNull(target)
            val now = SystemClock.uptimeMillis()
            for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, rect.exactCenterX(), rect.exactCenterY(), 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                automation.injectInputEvent(event, false)
                event.recycle()
                if (action == MotionEvent.ACTION_DOWN) SystemClock.sleep(10)
            }
        }
    }

    private fun frameCounters(snapshot: JSONObject): JSONObject = JSONObject().apply {
        put("observedElapsedMs", SystemClock.elapsedRealtime())
        for (key in listOf("positionMs", "displayedFrames", "lostFrames", "decodedFrames")) {
            put(key, if (snapshot.has(key) && !snapshot.isNull(key)) snapshot.optLong(key) else JSONObject.NULL)
        }
    }

    private fun traceSnapshot(activity: Activity?): JSONObject {
        val manager = activity?.javaClass?.getMethod("getSupportFragmentManager")?.invoke(activity) ?: return JSONObject()
        val fragments = manager.javaClass.getMethod("getFragments").invoke(manager) as List<*>
        val fragment = fragments.firstOrNull { it?.javaClass?.simpleName?.endsWith("VideoPlayerFragment") == true } ?: return JSONObject()
        return JSONObject(fragment.javaClass.getMethod("getBenchmarkTrace").invoke(fragment) as String)
    }

    private fun snapshot(activity: Activity?): JSONObject {
        val result = JSONObject()
        try {
            val manager = activity?.javaClass?.getMethod("getSupportFragmentManager")?.invoke(activity) ?: return result
            val fragments = manager.javaClass.getMethod("getFragments").invoke(manager) as List<*>
            val fragment = fragments.firstOrNull { it?.javaClass?.simpleName?.endsWith("VideoPlayerFragment") == true } ?: return result
            val diagnostic = fragment.javaClass.methods.firstOrNull { it.name == "getBenchmarkSnapshot" }
            if (diagnostic != null) return JSONObject(diagnostic.invoke(fragment) as String)
            var type: Class<*>? = fragment.javaClass
            var field: java.lang.reflect.Field? = null
            while (type != null && field == null) {
                field = try { type.getDeclaredField("player") } catch (_: NoSuchFieldException) { null }
                type = type.superclass
            }
            field?.isAccessible = true
            val player = field?.get(fragment) ?: return result
            fun call(name: String) = player.javaClass.getMethod(name).invoke(player)
            result.put("positionMs", call("getTime")).put("durationMs", call("getLength"))
                .put("playing", call("isPlaying")).put("wantsPlayback", call("isPlaying")).put("engine", "VLC")
            // Older APKs lack the diagnostic entry point. A single-file fixture can be
            // checked for completion through libtorrent's selected-file progress.
            try {
                val service = activity.javaClass.getMethod("getService").invoke(activity)
                val torrent = service?.javaClass?.getMethod("getCurrentTorrent")?.invoke(service)
                if (torrent != null) {
                    val size = (torrent.javaClass.getMethod("getVideoSize").invoke(torrent) as Number).toLong()
                    val handle = torrent.javaClass.getMethod("getTorrentHandle").invoke(torrent)
                    val status = handle.javaClass.getMethod("status").invoke(handle)
                    val progress = (status.javaClass.getMethod("progress").invoke(status) as Number).toDouble().coerceIn(0.0, 1.0)
                    result.put("fileSize", size).put("downloadBytes", (size * progress).toLong())
                }
            } catch (_: ReflectiveOperationException) { }
            val media = call("getMedia")
            if (media != null) try {
                val stats = media.javaClass.getMethod("getStats").invoke(media)
                if (stats != null) {
                    for ((key, fieldName) in mapOf("displayedFrames" to "displayedPictures", "lostFrames" to "lostPictures", "decodedFrames" to "decodedVideo"))
                        result.put(key, stats.javaClass.getField(fieldName).get(stats))
                }
            } finally { media.javaClass.getMethod("release").invoke(media) }
        } catch (error: ReflectiveOperationException) { result.put("snapshotError", error.toString()) }
        catch (error: IllegalStateException) { result.put("snapshotError", error.toString()) }
        return result
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) {
        if (!activity.javaClass.simpleName.endsWith("VideoPlayerActivity")) return
        current[0] = activity
        frameCollector?.attach(activity, frameHandler!!)
        val decor = activity.window.decorView
        decor.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnPreDrawListener(this)
                firstDraw.compareAndSet(0, SystemClock.elapsedRealtimeNanos())
                return true
            }
        })
    }
    override fun onActivityResumed(activity: Activity) {
        if (activity.packageName == targetContext.packageName) upgradeActivityResumed.countDown()
        if (activity === current[0]) resumed.countDown()
    }
    override fun onActivityDestroyed(activity: Activity) {
        if (activity === current[0]) frameCollector?.detach(activity)
        if (activity === current[0]) current[0] = null
    }
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
}
