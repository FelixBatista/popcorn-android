// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.service

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import butter.droid.base.library.LibraryActivity
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.utils.LibraryStore
import org.json.JSONObject
import org.popcorntime.shared.LibraryKey
import org.popcorntime.shared.LibraryKind
import org.popcorntime.shared.WatchNextPolicy
import timber.log.Timber
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Publishes only the active profile's unfinished titles after explicit opt-in. */
object WatchNextPublisher {
    private val worker = Executors.newSingleThreadExecutor()
    private const val PREFIX = "popcorntime-plan3:"
    private const val STATE = "watch-next-state"

    fun sync(context: Context, finished: (() -> Unit)? = null) {
        val app = context.applicationContext
        worker.execute {
            try {
                if (Build.VERSION.SDK_INT >= 26) runCatching { publish(app) }
                    .onFailure { Timber.w(it, "Watch Next provider unavailable") }
            } finally { finished?.invoke() }
        }
    }

    /** A launcher dismissal is authoritative even if the provider row is still browsable. */
    fun onProgramDismissed(context: Context, rowId: Long, finished: (() -> Unit)? = null) {
        val app = context.applicationContext
        worker.execute {
            try {
                if (Build.VERSION.SDK_INT >= 26 && rowId >= 0) {
                    runCatching { dismiss(app, rowId) }
                        .onFailure { Timber.w(it, "Could not dismiss Watch Next program") }
                }
            } finally { finished?.invoke() }
        }
    }

    @RequiresApi(26)
    private fun dismiss(context: Context, rowId: Long) {
        val resolver = context.contentResolver
        val uri = ContentUris.withAppendedId(TvContract.WatchNextPrograms.CONTENT_URI, rowId)
        val projection = arrayOf(
            TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, TvContract.BaseTvColumns.COLUMN_PACKAGE_NAME,
        )
        val id = resolver.query(uri, projection, null, null, null)?.use {
            if (it.moveToFirst() && it.getString(1) == context.packageName)
                it.getString(0)?.takeIf { value -> value.startsWith(PREFIX) }
            else null
        } ?: return
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        val previous = state.getString(id, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        // Persist the dismissal before deleting the row, so subsequent syncs cannot recreate it.
        if (previous != null) {
            previous.put("dismissed", true)
            if (!state.edit().putString(id, previous.toString()).commit()) return
        } else {
            // A row can outlive a failed state write. Recover its session from the active library.
            val profile = LibraryStore.activeProfileId(context)
            val entry = LibraryStore.entries(context, profile).firstOrNull {
                PREFIX + digest("$profile|${it.record.key.storageId}") == id
            }
            val session = entry?.sessionId ?: if (entry != null) "legacy" else null
            if (session != null) {
                val value = JSONObject().apply {
                    put("session", session)
                    put("engaged", entry?.watchedAt ?: 0L)
                    put("dismissed", true)
                }
                if (!state.edit().putString(id, value.toString()).commit()) return
            }
        }
        resolver.delete(uri, null, null)
    }

    @RequiresApi(26)
    private fun publish(context: Context) {
        val resolver = context.contentResolver
        val uri = TvContract.WatchNextPrograms.CONTENT_URI
        val projection = arrayOf(
            "_id", TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID,
            TvContract.WatchNextPrograms.COLUMN_BROWSABLE, TvContract.BaseTvColumns.COLUMN_PACKAGE_NAME,
        )
        val rows = mutableListOf<WatchNextPolicy.Row>()
        // A missing or inaccessible provider must never be treated as an empty provider.
        val cursor = resolver.query(uri, projection, null, null, null) ?: return
        cursor.use {
            while (it.moveToNext()) {
                val id = it.getString(1) ?: continue
                if (it.getString(3) == context.packageName && id.startsWith(PREFIX)) {
                    rows.add(WatchNextPolicy.Row(id, it.getLong(0), it.getInt(2) != 0))
                }
            }
        }

        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        val remembered = state.all.mapNotNull { (id, value) ->
            val json = (value as? String)?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?: return@mapNotNull null
            val session = json.optString("session").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            id to WatchNextPolicy.Remembered(session, json.optLong("engaged"), json.optBoolean("dismissed"))
        }.toMap()
        // A previous deletion may have failed after the dismissal was persisted. Retry it
        // before planning, so a browsable row cannot clear the stored dismissal.
        val dismissedRows = rows.filter { remembered[it.id]?.dismissed == true }
        for (row in dismissedRows) {
            if (resolver.delete(ContentUris.withAppendedId(uri, row.rowId), null, null) <= 0) return
            rows.remove(row)
        }
        val profile = LibraryStore.activeProfileId(context)
        val enabled = LibraryStore.watchNextEnabled(context)
        val entries = if (enabled) LibraryStore.entries(context, profile) else emptyList()
        val byId = entries.associateBy { PREFIX + digest("$profile|${it.record.key.storageId}") }
        val candidates = byId.map { (id, entry) ->
            val record = entry.record
            // Switching profiles invalidates the write token while leaving progress intact.
            // Keep the previous session identity so a launcher dismissal survives the switch.
            val session = entry.sessionId ?: remembered[id]?.session ?: "legacy"
            WatchNextPolicy.Candidate(id, record.key, session, record.positionMs,
                record.durationMs, entry.watchedAt, record.completed || record.deleted, record.continueWatching)
        }
        val plan = WatchNextPolicy.plan(enabled, candidates, rows, remembered) ?: return
        fun stillCurrent() = profile == LibraryStore.activeProfileId(context) &&
            enabled == LibraryStore.watchNextEnabled(context)

        val deleted = mutableSetOf<Long>()
        for (rowId in plan.deletes) {
            if (!stillCurrent()) return
            if (runCatching { resolver.delete(ContentUris.withAppendedId(uri, rowId), null, null) }.isSuccess) {
                deleted.add(rowId)
            }
        }
        val next = plan.retained.toMutableMap()
        for (upsert in plan.upserts) {
            if (!stillCurrent()) return
            val candidate = upsert.candidate
            val entry = byId[candidate.id] ?: continue
            val oldRow = rows.firstOrNull { it.id == candidate.id }
            // A hidden row must be removed before a new viewing session can be published.
            if (upsert.rowId == null && oldRow != null && oldRow.rowId !in deleted) {
                remembered[candidate.id]?.let { next[candidate.id] = it }
                continue
            }
            val values = values(context, profile, candidate.id, entry)
            val rowId = upsert.rowId
            val saved = runCatching {
                if (rowId == null) resolver.insert(uri, values) != null
                else resolver.update(ContentUris.withAppendedId(uri, rowId), values, null, null) > 0
            }.onFailure { Timber.w(it, "Could not update Watch Next program") }.getOrDefault(false)
            if (saved) next[candidate.id] = WatchNextPolicy.Remembered(candidate.session, candidate.engagedAt)
            else remembered[candidate.id]?.let { next[candidate.id] = it }
        }
        if (!stillCurrent()) return
        val editor = state.edit().clear()
        for ((id, item) in next) {
            editor.putString(id, JSONObject().apply {
                put("session", item.session)
                put("engaged", item.engagedAt)
                put("dismissed", item.dismissed)
            }.toString())
        }
        editor.commit()
    }

    @RequiresApi(26)
    private fun values(
        context: Context, profile: String, id: String, entry: LibraryStore.Entry,
    ): ContentValues {
        val record = entry.record
        val episode = entry.info?.getMedia() as? Episode
        val isEpisode = record.key.kind == LibraryKind.EPISODE
        val target = Intent(context, WatchNextActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.Builder().scheme("popcorntime").authority("watch-next")
                .appendPath(profile).appendPath(record.key.storageId).build()
        }
        return ContentValues().apply {
            put(TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, id)
            put(TvContract.WatchNextPrograms.COLUMN_CONTENT_ID, digest(record.key.storageId))
            put(TvContract.WatchNextPrograms.COLUMN_TYPE, if (isEpisode)
                TvContract.WatchNextPrograms.TYPE_TV_EPISODE else TvContract.WatchNextPrograms.TYPE_MOVIE)
            put(TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
            put(TvContract.WatchNextPrograms.COLUMN_TITLE, entry.info?.getShowTitle()?.takeIf { it.isNotBlank() } ?: record.title)
            if (isEpisode) {
                put(TvContract.WatchNextPrograms.COLUMN_SERIES_ID,
                    digest(LibraryKey(record.key.provider, LibraryKind.SERIES, record.key.titleId).storageId))
                put(TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE,
                    entry.info?.getShowEpisodeTitle()?.takeIf { it.isNotBlank() } ?: episode?.title ?: record.title)
                episode?.season?.takeIf { it > 0 }?.let { put(TvContract.WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER, it.toString()) }
                episode?.episode?.takeIf { it > 0 }?.let { put(TvContract.WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, it.toString()) }
            }
            entry.info?.getImageUrl()?.takeIf(String::isNotBlank)?.let {
                put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, it)
            }
            put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI, target.toUri(Intent.URI_INTENT_SCHEME))
            put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, record.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            record.durationMs?.takeIf { it > 0 }?.let {
                put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, entry.watchedAt)
        }
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** Resolves launcher links against the currently active local profile. */
class WatchNextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        val segments = uri?.pathSegments.orEmpty()
        if (uri?.scheme == "popcorntime" && uri.authority == "watch-next" && segments.size == 2 &&
            segments[0] == LibraryStore.activeProfileId(this)) {
            startActivity(Intent(this, LibraryActivity::class.java).putExtra(LibraryActivity.EXTRA_OPEN_KEY, segments[1]))
        }
        finish()
    }
}

class WatchNextReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        if (Build.VERSION.SDK_INT >= 26 && intent.action == TvContract.ACTION_WATCH_NEXT_PROGRAM_BROWSABLE_DISABLED &&
            intent.hasExtra(TvContract.EXTRA_WATCH_NEXT_PROGRAM_ID)) {
            WatchNextPublisher.onProgramDismissed(context, intent.getLongExtra(TvContract.EXTRA_WATCH_NEXT_PROGRAM_ID, -1)) {
                pending.finish()
            }
        } else WatchNextPublisher.sync(context) { pending.finish() }
    }
}
