// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content.preferences

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.text.format.DateFormat
import androidx.fragment.app.FragmentActivity
import butter.droid.base.BuildConfig
import butter.droid.base.Constants
import butter.droid.base.R
import butter.droid.base.fragments.dialog.ChangeLogDialogFragment
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.manager.updater.ButterUpdateManager
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StorageUtils
import butter.droid.base.utils.SmartDownloads
import butter.droid.base.utils.VersionUtils
import butter.droid.base.vlc.VLCOptions
import java.util.Locale

interface PreferencesHandler {
    enum class SelectionMode { NORMAL, ADVANCED_CHOICE, SIMPLE_CHOICE, COLOR, NUMBER, NUMBER_SEEK, DIRECTORY }
    fun openListSelection(
        title: String, items: Array<String>?, mode: SelectionMode, currentValue: Any?,
        lowLimit: Int, highLimit: Int, onClickListener: OnSelectionListener
    )
    fun showMessage(message: String)
    fun interface OnSelectionListener { fun onSelection(position: Int, value: Any?) }

    companion object { const val ABOUT = "about" }

    object ItemsGenerator {
        @JvmStatic fun generate(handler: PreferencesHandler, updateManager: ButterUpdateManager?, isTV: Boolean): List<PrefItem> =
            if (handler is Context) generate(handler, handler, updateManager, isTV) else emptyList()

        @JvmStatic fun generate(context: Context, handler: PreferencesHandler, updateManager: ButterUpdateManager?, isTV: Boolean): List<PrefItem> =
            Settings(context, handler, updateManager, isTV).build()
    }
}

private class Settings(
    private val context: Context,
    private val handler: PreferencesHandler,
    private val updateManager: ButterUpdateManager?,
    private val isTV: Boolean
) {
    private val rows = mutableListOf<PrefItem>()
    private fun text(id: Int) = context.getString(id)
    private val defaultStorage by lazy { StorageUtils.getIdealCacheDirectory(context).absolutePath }

    private fun section(title: Int) {
        rows += PrefItem.newBuilder(context).setTitleResource(title).build()
    }

    private fun row(
        title: Int, icon: Int, key: String, default: Any, next: Boolean = false,
        click: ((PrefItem) -> Unit)? = null, subtitle: (PrefItem) -> String = { "" }
    ) {
        rows += PrefItem.newBuilder(context).setTitleResource(title).setIconResource(icon)
            .setPreferenceKey(key).setDefaultValue(default).hasNext(next)
            .setOnClickListener(click?.let { action -> PrefItem.OnClickListener(action) })
            .setSubtitleGenerator { subtitle(it) }.build()
    }

    private fun toggle(title: Int, icon: Int, key: String, default: Boolean, next: Boolean = false,
                       enabledText: Int = R.string.enabled, changed: ((Boolean) -> Unit)? = null) {
        row(title, icon, key, default, next,
            click = {
                val enabled = !(it.value as Boolean)
                it.saveValue(enabled)
                changed?.invoke(enabled)
            },
            subtitle = { text(if (it.value as Boolean) enabledText else R.string.disabled) })
    }

    private fun select(item: PrefItem, values: Array<String>?, mode: PreferencesHandler.SelectionMode,
                       current: Any?, low: Int = 0, high: Int = 0, selected: (Int, Any?) -> Unit) {
        handler.openListSelection(item.title, values, mode, current, low, high,
            PreferencesHandler.OnSelectionListener(selected))
    }

    private fun language(title: Int, key: String, default: String, array: Int, empty: Int, restart: Boolean) {
        val noLanguage = if (key == Prefs.SUBTITLE_DEFAULT) SubsProvider.SUBTITLE_LANGUAGE_NONE else ""
        row(title, R.drawable.ic_prefs_app_language.takeIf { array == R.array.translation_languages }
            ?: R.drawable.ic_prefs_subtitle_lang, key, default, true,
            click = { item ->
                val languages = context.resources.getStringArray(array).apply {
                    if (array == R.array.translation_languages) sort()
                }
                val options = arrayOf(text(empty)) + languages.map {
                    val locale = LocaleUtils.toLocale(it)
                    locale.getDisplayName(locale)
                }
                val current = item.value as String
                val position = if (current.isEmpty() || current == noLanguage) 0 else languages.indexOf(current) + 1
                select(item, options, PreferencesHandler.SelectionMode.ADVANCED_CHOICE, position) { index, _ ->
                    if (index == 0) {
                        if (noLanguage.isEmpty()) item.clearValue() else item.saveValue(noLanguage)
                    } else languages.getOrNull(index - 1)?.let(item::saveValue)
                    if (restart) handler.showMessage(text(R.string.restart_effect))
                }
            },
            subtitle = { item ->
                val code = item.value as String
                if (code.isEmpty() || code == noLanguage) text(empty) else LocaleUtils.toLocale(code).let { it.getDisplayName(it) }
            })
    }

    private fun number(title: Int, icon: Int, key: String, default: Int, low: Int, high: Int,
                       scale: Int = 1, speed: Boolean = false, subtitle: (Int) -> String) {
        row(title, icon, key, default, true,
            click = { item ->
                val value = item.value as Int
                val mode = if (scale == 1) PreferencesHandler.SelectionMode.NUMBER else PreferencesHandler.SelectionMode.NUMBER_SEEK
                // The phone seek dialog expects bytes per second and converts to kB/s.
                val current = if (mode == PreferencesHandler.SelectionMode.NUMBER_SEEK && !isTV) value else value / scale
                select(item, null, mode, current, low, high) { _, selected ->
                    (selected as? Int)?.let { item.saveValue(it * scale) }
                }
            },
            subtitle = { subtitle((it.value as Int) / if (speed) scale else 1) })
    }

    fun build(): List<PrefItem> {
        val simple = PreferencesHandler.SelectionMode.SIMPLE_CHOICE
        val advanced = PreferencesHandler.SelectionMode.ADVANCED_CHOICE
        section(R.string.general)
        val providers = if (isTV) arrayOf(text(R.string.title_movies), text(R.string.title_shows))
            else arrayOf(text(R.string.title_movies), text(R.string.title_shows), text(R.string.title_anime))
        row(R.string.default_view, R.drawable.ic_prefs_default_view, Prefs.DEFAULT_PROVIDER, ProviderManager.PROVIDER_TYPE_MOVIE,
            click = { item ->
                val choices = if (!isTV && ServiceEndpoints.anime(context).isEmpty()) providers.take(2).toTypedArray() else providers
                select(item, choices, simple, (item.value as Int).takeIf { it in choices.indices } ?: 0) { pos, _ ->
                    if (pos in choices.indices) item.saveValue(pos)
                }
            },
            subtitle = { providers.getOrNull(it.value as Int) ?: providers.first() })
        row(R.string.service_endpoints_title, R.drawable.ic_prefs_dht, Prefs.API_SOURCES, "", true,
            click = {
                val intent = Intent(context, ServiceEndpointsActivity::class.java)
                if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }, subtitle = { text(R.string.service_endpoints_summary) })
        row(R.string.default_player, R.drawable.ic_prefs_default_player, Prefs.DEFAULT_PLAYER, "",
            click = { item ->
                val players = DefaultPlayer.getVideoPlayerApps().entries.sortedBy { it.value.lowercase(Locale.ROOT) }
                val options = arrayOf(text(R.string.internal_player)) + players.map { it.value }
                val position = players.indexOfFirst { it.key == item.value } + 1
                select(item, options, advanced, position) { index, _ ->
                    if (index == 0) DefaultPlayer.set("", "")
                    else players.getOrNull(index - 1)?.let { DefaultPlayer.set(it.value, it.key) }
                }
            }, subtitle = { PrefUtils.get(context, Prefs.DEFAULT_PLAYER_NAME, text(R.string.internal_player)) })
        val qualities = arrayOf("auto", "4320p", "2160p", "1440p", "1080p", "720p", "480p", "360p")
        fun qualityLabels() = qualities.map {
            if (it == "auto") butter.droid.base.utils.StreamRecommendations.automaticLabel(context) else it
        }.toTypedArray()
        row(R.string.adaptive_panel_resolution, R.drawable.ic_action_quality, Prefs.QUALITY_DEFAULT, "auto", true,
            click = { item -> select(item, qualityLabels(), simple, qualities.indexOf(item.value)) { pos, _ ->
                qualities.getOrNull(pos)?.let(item::saveValue)
            } }, subtitle = { item -> if (item.value == "auto")
                butter.droid.base.utils.StreamRecommendations.automaticLabel(context) else item.value.toString() })
        toggle(R.string.adaptive_test_enabled, R.drawable.ic_action_quality, Prefs.ADAPTIVE_TEST_ENABLED, true,
            changed = { if (it) butter.droid.base.utils.AdaptiveNetworkProbe.start(context, true) })
        row(R.string.adaptive_retest, R.drawable.ic_action_quality, "adaptive_retest", false,
            click = { butter.droid.base.utils.AdaptiveNetworkProbe.start(context, true) })
        language(R.string.i18n_language, Prefs.LOCALE, "", R.array.translation_languages, R.string.device_language, true)
        if (!isTV) toggle(R.string.stream_over_wifi_only, R.drawable.ic_prefs_wifi_only, Prefs.WIFI_ONLY, true)

        section(R.string.localization)
        val titleValues = arrayOf("translated-origin", "origin-translated", "translated", "origin")
        val titleLabels = arrayOf(text(R.string.translate_option_translated_original), text(R.string.translate_option_original_translated),
            text(R.string.translate_option_translated), text(R.string.translate_option_original))
        row(R.string.translate_title, R.drawable.ic_prefs_app_language, Prefs.TRANSLATE_TITLE, titleValues[0], true,
            click = { item -> select(item, titleLabels, simple, titleValues.indexOf(item.value)) { pos, _ ->
                titleValues.getOrNull(pos)?.let(item::saveValue)
            } }, subtitle = { titleLabels.getOrNull(titleValues.indexOf(it.value)) ?: titleLabels.last() })
        toggle(R.string.translate_synopsis, R.drawable.ic_prefs_app_language, Prefs.TRANSLATE_SYNOPSIS, true)
        toggle(R.string.translate_poster, R.drawable.ic_prefs_app_language, Prefs.TRANSLATE_POSTER, true)
        toggle(R.string.translate_episodes, R.drawable.ic_prefs_app_language, Prefs.TRANSLATE_EPISODES, true)
        language(R.string.content_language, Prefs.CONTENT_LOCALE, "", R.array.translation_languages, R.string.same_language, true)
        toggle(R.string.only_selected_language, R.drawable.ic_prefs_app_language, Prefs.CONTENT_LOCALE_ONLY, false)

        section(R.string.subtitles)
        fun color(title: Int, icon: Int, key: String, default: Int) {
            row(title, icon, key, default, true,
                click = { item -> select(item, null, PreferencesHandler.SelectionMode.COLOR, item.value) { _, value -> item.saveValue(value) } },
                subtitle = { String.format(Locale.ROOT, "#%06X", (it.value as Int) and 0xffffff) })
        }
        color(R.string.subtitle_color, R.drawable.ic_prefs_subtitle_color, Prefs.SUBTITLE_COLOR, Color.WHITE)
        row(R.string.subtitle_size, R.drawable.ic_prefs_subtitle_size, Prefs.SUBTITLE_SIZE,
            context.resources.getInteger(R.integer.player_subtitles_default_text_size), true,
            click = { item ->
                val auto = PrefUtils.get(context, Prefs.SUBTITLE_SIZE_AUTO, false)
                val value = if (auto) context.resources.getInteger(R.integer.player_subtitles_default_text_size) else item.value
                select(item, null, PreferencesHandler.SelectionMode.NUMBER, value, 10, 60) { _, selected ->
                    PrefUtils.save(context, Prefs.SUBTITLE_SIZE_AUTO, false)
                    item.saveValue(selected)
                }
            }, subtitle = { if (PrefUtils.get(context, Prefs.SUBTITLE_SIZE_AUTO, false)) text(R.string.subtitle_size_auto_description) else it.value.toString() })
        toggle(R.string.subtitle_size_auto, R.drawable.ic_prefs_subtitle_size, Prefs.SUBTITLE_SIZE_AUTO, false,
            enabledText = R.string.subtitle_size_auto_description)
        color(R.string.subtitle_stroke_color, R.drawable.ic_prefs_subtitle_stroke_color, Prefs.SUBTITLE_STROKE_COLOR, Color.BLACK)
        number(R.string.subtitle_stroke_width, R.drawable.ic_prefs_subtitle_stroke_width, Prefs.SUBTITLE_STROKE_WIDTH, 2, 0, 5) { it.toString() }
        language(R.string.default_subtitle_language, Prefs.SUBTITLE_DEFAULT, "en", R.array.subtitle_languages, R.string.no_default_set, false)

        section(R.string.torrents)
        toggle(R.string.plan3_smart_downloads, R.drawable.ic_prefs_download_limit, SmartDownloads.ENABLED, false)
        toggle(R.string.plan3_smart_downloads_metered, R.drawable.ic_prefs_wifi_only, SmartDownloads.ALLOW_METERED, false)
        number(R.string.plan3_smart_downloads_quota, R.drawable.ic_prefs_storage_location,
            SmartDownloads.QUOTA_GIB, 2, 1, 100) { "$it GiB" }
        number(R.string.max_connections, R.drawable.ic_prefs_connections, Prefs.LIBTORRENT_CONNECTION_LIMIT, 200, 0, 1800) { "$it connections" }
        val speedLabel: (Int) -> String = { if (it == 0) text(R.string.unlimited) else "$it kB/s" }
        number(R.string.download_speed, R.drawable.ic_prefs_download_limit, Prefs.LIBTORRENT_DOWNLOAD_LIMIT, 0, 0, 3000, 1000, true, speedLabel)
        number(R.string.upload_speed, R.drawable.ic_prefs_upload_limit, Prefs.LIBTORRENT_UPLOAD_LIMIT, 0, 0, 3000, 1000, true, speedLabel)
        row(R.string.storage_location, R.drawable.ic_prefs_storage_location, Prefs.STORAGE_LOCATION,
            "", true,
            click = { item ->
                val current = item.value.toString().ifEmpty { defaultStorage }
                select(item, null, PreferencesHandler.SelectionMode.DIRECTORY, current) { _, selected ->
                    if (selected == null) item.clearValue() else item.saveValue(selected)
                }
            }, subtitle = { it.value.toString().ifEmpty { text(R.string.storage_automatic) } })
        toggle(R.string.remove_cache, R.drawable.ic_prefs_remove_cache, Prefs.REMOVE_CACHE, true)

        section(R.string.advanced)
        val hardwareLabels = arrayOf(text(R.string.hw_automatic), text(R.string.disabled), text(R.string.hw_decoding), text(R.string.hw_full))
        row(R.string.hw_acceleration, R.drawable.ic_prefs_hw_accel, Prefs.HW_ACCELERATION, VLCOptions.HW_ACCELERATION_AUTOMATIC, true,
            click = { item -> select(item, hardwareLabels, simple, (item.value as Int) + 1) { pos, _ ->
                if (pos in hardwareLabels.indices) item.saveValue(pos - 1)
            } }, subtitle = { hardwareLabels.getOrNull((it.value as Int) + 1) ?: hardwareLabels[0] })
        val formats = arrayOf("RV16", "RV32", "YV12")
        val formatLabels = arrayOf(text(R.string.rgb16), text(R.string.rgb32), text(R.string.yuv))
        row(R.string.pixel_format, R.drawable.ic_prefs_pixel_format, Prefs.PIXEL_FORMAT, "RV16", true,
            click = { item -> select(item, formatLabels, simple, formats.indexOf(item.value)) { pos, _ ->
                formats.getOrNull(pos)?.let(item::saveValue)
            } }, subtitle = { formatLabels.getOrNull(formats.indexOf(it.value)) ?: formatLabels[0] })
        if (!isTV) toggle(R.string.show_vpn, R.drawable.ic_nav_vpn, Prefs.SHOW_VPN, true)

        section(R.string.updates)
        toggle(R.string.auto_updates, R.drawable.ic_prefs_auto_update, Prefs.AUTOMATIC_UPDATES, true,
            changed = { enabled -> if (enabled) updateManager?.checkUpdates(false) })
        row(R.string.check_for_updates, R.drawable.ic_prefs_check_update, ButterUpdateManager.LAST_UPDATE_CHECK, 0L,
            click = {
                val manager = updateManager
                if (manager == null) handler.showMessage(text(R.string.update_check_unavailable))
                else manager.checkUpdatesManually { result ->
                    val host = context as? android.app.Activity
                    if (host != null && (host.isFinishing || host.isDestroyed)) return@checkUpdatesManually
                    val message = when (result) {
                        ButterUpdateManager.CheckResult.AVAILABLE -> R.string.update_available
                        ButterUpdateManager.CheckResult.CURRENT -> R.string.update_check_current
                        ButterUpdateManager.CheckResult.UNAVAILABLE -> R.string.update_check_unavailable
                        ButterUpdateManager.CheckResult.FAILED -> R.string.update_check_failed
                        ButterUpdateManager.CheckResult.BUSY -> R.string.update_check_busy
                    }
                    handler.showMessage(text(message))
                }
            }, subtitle = {
                val timestamp = PrefUtils.get(context, ButterUpdateManager.LAST_UPDATE_CHECK, 0L)
                if (timestamp <= 0L) "${text(R.string.last_check)}: —" else {
                    val date = DateFormat.getDateFormat(context).format(timestamp)
                    val time = DateFormat.getTimeFormat(context).format(timestamp)
                    "${text(R.string.last_check)}: $date $time"
                }
            })
        section(R.string.about_app)
        fun external(title: Int, icon: Int, url: String) {
            row(title, icon, "", "", click = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                } catch (_: ActivityNotFoundException) {
                    handler.showMessage(text(R.string.settings_link_open_failed))
                } catch (_: SecurityException) {
                    handler.showMessage(text(R.string.settings_link_open_failed))
                }
            }, subtitle = { text(R.string.tap_to_open) })
        }
        if (!BuildConfig.DEBUG && !isTV) external(R.string.report_a_bug, R.drawable.ic_prefs_report_bug,
            "https://github.com/popcorn-official/popcorn-android/issues/new")
        row(R.string.changelog, R.drawable.ic_prefs_changelog, "", "", click = {
            (context as? FragmentActivity)?.let { ChangeLogDialogFragment().show(it.supportFragmentManager, "prefs_fragment") }
        }, subtitle = { text(R.string.tap_to_open) })
        external(R.string.open_source_licenses, R.drawable.ic_prefs_open_source, Constants.GIT_URL + "/blob/master/NOTICE.md")
        row(R.string.version, R.drawable.ic_prefs_version, "", "", subtitle = {
            try {
                @Suppress("DEPRECATION")
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                "${info.versionName} - ${VersionUtils.getBuildAbi()}"
            } catch (_: PackageManager.NameNotFoundException) { "?.? (?) - ?" }
        })
        row(R.string.about_app, R.drawable.ic_prefs_about, "", "", click = { handler.showMessage(PreferencesHandler.ABOUT) },
            subtitle = { text(R.string.tap_to_open) })
        return rows
    }
}
