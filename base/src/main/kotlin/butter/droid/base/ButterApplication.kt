// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base

import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.multidex.MultiDex
import butter.droid.base.beaming.BeamManager
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.updater.ButterUpdateManager
import butter.droid.base.utils.StreamCache
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StorageUtils
import com.sjl.foreground.Foreground
import com.squareup.picasso.Picasso
import timber.log.Timber
import java.io.File
import javax.inject.Inject

/** Initializes shared services after the platform application has injected them. */
open class ButterApplication : Application(), ButterUpdateManager.Listener {
    @set:Inject lateinit var picasso: Picasso
    @set:Inject lateinit var updateManager: ButterUpdateManager

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        MultiDex.install(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        systemLanguage = LocaleUtils.getCurrentAsString()
    }

    override fun onTerminate() {
        BeamManager.getInstance(this).onDestroy()
        super.onTerminate()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        systemLanguage = LocaleUtils.getCurrentAsString()

        if (!PrefUtils.get(this, Prefs.LANGUAGE_DEFAULTS_MIGRATED, false)) {
            if (!PrefUtils.contains(this, Prefs.SUBTITLE_DEFAULT)) PrefUtils.save(this, Prefs.SUBTITLE_DEFAULT, "en")
            PrefUtils.save(this, Prefs.LANGUAGE_DEFAULTS_MIGRATED, true)
        }
        if (!PrefUtils.get(this, Prefs.SUBTITLE_SIZE_DEFAULT_MIGRATED, false)) {
            if (!PrefUtils.contains(this, Prefs.SUBTITLE_SIZE)) PrefUtils.save(this, Prefs.SUBTITLE_SIZE_AUTO, true)
            PrefUtils.save(this, Prefs.SUBTITLE_SIZE_DEFAULT_MIGRATED, true)
        }

        Foreground.init(this)
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        updateManager.setListener(this)
        updateManager.checkUpdates(false)

        val path = File(PrefUtils.get(this, Prefs.STORAGE_LOCATION, StorageUtils.getIdealCacheDirectory(this).toString()))
        val directory = File(path, "torrents")
        if (PrefUtils.get(this, Prefs.REMOVE_CACHE, true)) {
            // Older installations may contain user files in the same directory.
            StreamCache.clearOwned(directory)
        } else {
            val status = File(directory, "status.json")
            if (!status.delete()) Timber.w("Could not delete file: %s", status.absolutePath)
        }
        Timber.d("Storage locations: %s", StorageUtils.getAllStorageLocations(this))
        Timber.i("Chosen cache location: %s", directory)
        Picasso.setSingletonInstance(picasso)
    }

    override fun updateAvailable(updateFile: String) {
        if (updateFile.isEmpty()) return
        val uri = FileProvider.getUriForFile(this, "$packageName.provider", File(updateFile))
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, ButterUpdateManager.ANDROID_PACKAGE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val notification = NotificationCompat.Builder(this)
            .setSmallIcon(R.drawable.ic_notif_logo)
            .setContentTitle(getString(R.string.update_available))
            .setContentText(getString(R.string.press_install))
            .setAutoCancel(true)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
            .build()
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(ButterUpdateManager.NOTIFICATION_ID, notification)
    }

    companion object {
        private var instance: ButterApplication? = null
        private var systemLanguage: String? = null

        @JvmStatic fun getAppContext(): ButterApplication = checkNotNull(instance) { "Application is not initialized" }
        @JvmStatic fun getSystemLanguage(): String = systemLanguage.orEmpty()
        @JvmStatic fun getStreamDir(): String {
            val context = getAppContext()
            val path = File(PrefUtils.get(context, Prefs.STORAGE_LOCATION, StorageUtils.getIdealCacheDirectory(context).toString()))
            return StreamCache.prepare(File(path, "torrents")).toString()
        }
    }
}
